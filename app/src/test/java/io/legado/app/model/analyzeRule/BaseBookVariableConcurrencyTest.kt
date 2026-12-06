package io.legado.app.model.analyzeRule

import io.legado.app.data.entities.BaseBook
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * BaseBook 变量写入协议的并发回归测试。
 *
 * 覆盖 BaseBook.putVariable 的完整协议：synchronized(variableMap) 内完成
 * 「variableMap 变更 + variable JSON 序列化」，并发写入后 JSON 必须与内存
 * map 一致，读侧永远不能看到撕裂/丢 key 的 JSON。这是书源 JS 通过
 * book.putVariable / book.putCustomVariable 写变量的实际执行路径。
 */
class BaseBookVariableConcurrencyTest {

    private class FakeBook(variable: String? = null) : BaseBook {
        override var name: String = ""
        override var author: String = ""
        override var bookUrl: String = ""
        override var kind: String? = null
        override var wordCount: String? = null
        override var infoHtml: String? = null
        override var tocHtml: String? = null
        override var variable: String? = variable

        override val variableMap: ConcurrentHashMap<String, String> by lazy {
            ConcurrentHashMap(GSON.fromJsonObject<Map<String, String>>(variable).getOrNull() ?: emptyMap())
        }

        private val bigVariables = ConcurrentHashMap<String, String>()

        override fun putBigVariable(key: String, value: String?) {
            if (value == null) {
                bigVariables.remove(key)
            } else {
                bigVariables[key] = value
            }
        }

        override fun getBigVariable(key: String): String? = bigVariables[key]
    }

    private val threadCount = 8
    private val putsPerThread = 300

    private fun runConcurrentWorkers(
        workerCount: Int = threadCount,
        timeoutMillis: Long = 30000,
        pool: ExecutorService = Executors.newFixedThreadPool(workerCount),
        worker: (Int) -> Unit
    ) {
        val ready = CountDownLatch(workerCount)
        val start = CountDownLatch(1)
        val done = CountDownLatch(workerCount)
        val errors = Collections.synchronizedList(mutableListOf<Throwable>())
        withTerminatedPool(pool) {
            try {
                repeat(workerCount) { index ->
                    pool.execute {
                        try {
                            ready.countDown()
                            assertTrue("等待并发启动超时", start.await(5, TimeUnit.SECONDS))
                            worker(index)
                        } catch (error: Throwable) {
                            errors.add(error)
                        } finally {
                            done.countDown()
                        }
                    }
                }
                assertTrue("等待 worker 就绪超时", ready.await(5, TimeUnit.SECONDS))
                start.countDown()
                assertTrue("并发写入超时", done.await(timeoutMillis, TimeUnit.MILLISECONDS))
                errors.firstOrNull()?.let { throw it }
            } finally {
                start.countDown()
            }
        }
    }

    private fun withTerminatedPool(pool: ExecutorService, block: () -> Unit) {
        var failure: Throwable? = null
        try {
            block()
        } catch (error: Throwable) {
            failure = error
            throw error
        } finally {
            try {
                pool.shutdownNow()
                assertTrue("线程池清理超时", pool.awaitTermination(5, TimeUnit.SECONDS))
            } catch (cleanupError: Throwable) {
                // 原始断言是诊断依据，清理失败只作为附加证据保留。
                if (failure == null) throw cleanupError
                failure.addSuppressed(cleanupError)
            }
        }
    }

    @Test
    fun `deleting a short variable also removes it from persisted json`() {
        val book = FakeBook()
        book.putVariable("key", "value")
        book.putVariable("key", null)
        assertEquals("", FakeBook(book.variable).getVariable("key"))
    }

    @Test
    fun `moving a short variable to big storage removes its stale json value`() {
        val book = FakeBook()
        book.putVariable("key", "short")
        val large = "x".repeat(10000)
        book.putVariable("key", large)
        assertEquals(large, book.getVariable("key"))
        assertTrue(GSON.fromJsonObject<Map<String, String>>(book.variable).getOrThrow().isEmpty())
    }

    @Test
    fun `timed out worker is interrupted and pool terminates`() {
        val pool = Executors.newFixedThreadPool(1)
        val exited = CountDownLatch(1)
        val blocked = CountDownLatch(1)
        var failure: AssertionError? = null
        withTerminatedPool(pool) {
            try {
                runConcurrentWorkers(workerCount = 1, timeoutMillis = 1000, pool = pool) {
                    try {
                        blocked.await(30, TimeUnit.SECONDS)
                    } finally {
                        exited.countDown()
                    }
                }
            } catch (error: AssertionError) {
                failure = error
            }
            assertTrue("必须保留并发超时断言", failure?.message == "并发写入超时")
            assertTrue("阻塞 worker 应在清理时退出", exited.await(1, TimeUnit.SECONDS))
            assertTrue("线程池应已终止", pool.isTerminated)
        }
    }

    @Test
    fun `cleanup failure is suppressed behind original worker failure`() {
        val delegate = Executors.newFixedThreadPool(1)
        val cleanupFailure = IllegalStateException("cleanup failure")
        val original = AssertionError("worker failure")
        val pool = object : ExecutorService by delegate {
            override fun awaitTermination(timeout: Long, unit: TimeUnit): Boolean {
                delegate.awaitTermination(timeout, unit)
                throw cleanupFailure
            }
        }
        withTerminatedPool(delegate) {
            var failure: Throwable? = null
            try {
                runConcurrentWorkers(workerCount = 1, pool = pool) { throw original }
            } catch (error: Throwable) {
                failure = error
            }
            assertTrue("清理异常不能覆盖原始 worker 失败", failure === original)
            assertTrue("清理异常应保留为 suppressed", failure?.suppressed?.contains(cleanupFailure) == true)
            assertTrue(delegate.isTerminated)
        }
    }

    @Test
    fun `concurrent putVariable keeps variable json consistent with map`() {
        val book = FakeBook()
        runConcurrentWorkers { t ->
            repeat(putsPerThread) { i ->
                book.putVariable("k${t}_$i", "v${t}_$i")
            }
        }
        // variable JSON 必须包含全部 key，且与内存 map 一致
        val jsonMap = GSON.fromJsonObject<Map<String, String>>(book.variable).getOrNull()!!
        assertEquals(threadCount * putsPerThread, jsonMap.size)
        assertEquals(book.variableMap, jsonMap)
    }

    @Test
    fun `concurrent putCustomVariable same key keeps valid json`() {
        val book = FakeBook()
        runConcurrentWorkers { t ->
            repeat(putsPerThread) { i ->
                book.putCustomVariable("第${t}页的楼层数量：$i")
            }
        }
        assertTrue("variable JSON 不应缺失 custom", book.variable!!.contains("custom"))
        assertTrue(book.getCustomVariable().isNotBlank())
    }

    @Test
    fun `big variable write during small writes stays readable`() {
        val book = FakeBook()
        val bigValue = "x".repeat(20000)
        runConcurrentWorkers { t ->
            repeat(putsPerThread) { i ->
                if (t == 0) {
                    book.putVariable("big$i", bigValue)
                    book.putVariable("small$i", "s$i")
                } else {
                    book.putVariable("k${t - 1}_$i", "v${t - 1}_$i")
                }
            }
        }
        // 大变量走 RuleBigData 存储，getVariable 需能读回；小变量在 JSON 中
        assertEquals(bigValue, book.getVariable("big0"))
        assertEquals("s0", book.getVariable("small0"))
        val jsonMap = GSON.fromJsonObject<Map<String, String>>(book.variable).getOrNull()!!
        assertTrue(jsonMap.containsKey("small0"))
        assertEquals(book.variableMap, jsonMap)
    }
}
