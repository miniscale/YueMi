package io.legado.app.ui.debug

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RegexTestExecutorTest {
    @Test(timeout = 10_000)
    fun `cancelled native work retains the single slot until it actually finishes`() = runBlocking {
        Executors.newFixedThreadPool(2).asCoroutineDispatcher().use { dispatcher ->
            val executor = RegexTestExecutor(dispatcher)
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            val published = AtomicInteger()
            val queuedRuns = AtomicInteger()
            val first = launch {
                executor.execute {
                    entered.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                    "obsolete"
                }
                published.incrementAndGet()
            }
            try {
                // 让调用方让出执行机会，使第一个 launch 能进入工作任务。
                kotlinx.coroutines.yield()
                assertTrue(entered.await(5, TimeUnit.SECONDS))
                first.cancel()
                val obsolete = launch {
                    executor.execute { queuedRuns.incrementAndGet() }
                }
                kotlinx.coroutines.yield()
                obsolete.cancelAndJoin()
                val latest = launch {
                    executor.execute { queuedRuns.incrementAndGet() }
                    published.incrementAndGet()
                }
                kotlinx.coroutines.yield()
                assertEquals(0, queuedRuns.get())
                release.countDown()
                first.join()
                latest.join()
                assertEquals(1, queuedRuns.get())
                assertEquals(1, published.get())
            } finally {
                release.countDown()
                first.cancelAndJoin()
            }
        }
    }

    @Test(timeout = 10_000)
    fun `failure releases the slot for the next request`() = runBlocking {
        val executor = RegexTestExecutor()
        try {
            executor.execute<Unit> { throw IllegalArgumentException("invalid pattern") }
        } catch (_: IllegalArgumentException) {
            // 可恢复的失败不能一直占用后续请求所需的执行槽。
        }
        assertEquals("next", executor.execute { "next" })
    }
}
