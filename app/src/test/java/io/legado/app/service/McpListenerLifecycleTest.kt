package io.legado.app.service

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class McpListenerLifecycleTest {

    @Test
    fun `关闭后排队的启动不执行也不发布结果`() = runTest {
        val executor = QueuedExecutor()
        val lifecycle = McpListenerLifecycle(executor)
        val session = lifecycle.openSession()
        var created = false
        var published = false
        session.start(
            create = { created = true; FakeListener("old", mutableListOf()) },
            onStarted = { published = true },
            onError = { _, error -> throw error },
        )
        session.close { throw it }
        executor.drain()
        assertFalse(created)
        assertFalse(published)
    }

    @Test
    fun `跨实例新监听必须等待旧监听关闭且旧收尾不会关闭新监听`() = runTest {
        val executor = QueuedExecutor()
        val lifecycle = McpListenerLifecycle(executor)
        val events = mutableListOf<String>()
        val first = lifecycle.openSession()
        first.start({ FakeListener("old", events) }, {}, { _, error -> throw error })
        executor.drain()
        val second = lifecycle.openSession()
        second.start({ FakeListener("new", events) }, {}, { _, error -> throw error })
        first.close { throw it }
        executor.drain()
        assertEquals(listOf("old:start", "old:stop", "new:start"), events)
        second.close { throw it }
        executor.drain()
        assertEquals("new:stop", events.last())
    }

    @Test
    fun `停止后延迟到主线程的成功回调不能发布状态`() = runTest {
        val executor = QueuedExecutor()
        val lifecycle = McpListenerLifecycle(executor)
        val session = lifecycle.openSession()
        var pendingUi: (() -> Unit)? = null
        var published = false
        session.start(
            create = { FakeListener("old", mutableListOf()) },
            onStarted = { token -> pendingUi = { if (session.isCurrent(token)) published = true } },
            onError = { _, error -> throw error },
        )
        executor.drain()
        session.close { throw it }
        pendingUi?.invoke()
        executor.drain()
        assertFalse(published)
    }

    @Test
    fun `连续改端口只发布最新代次且先关闭旧监听`() = runTest {
        val executor = QueuedExecutor()
        val lifecycle = McpListenerLifecycle(executor)
        val session = lifecycle.openSession()
        val events = mutableListOf<String>()
        val pendingUi = mutableListOf<() -> Unit>()
        val published = mutableListOf<String>()
        session.start(
            { FakeListener("A", events) },
            { token -> pendingUi.add { if (session.isCurrent(token)) published.add("A") } },
            { _, error -> throw error },
        )
        executor.drain()
        session.start(
            { FakeListener("B", events) },
            { token -> pendingUi.add { if (session.isCurrent(token)) published.add("B") } },
            { _, error -> throw error },
        )
        executor.drain()
        pendingUi.forEach { it() }
        assertEquals(listOf("A:start", "A:stop", "B:start"), events)
        assertEquals(listOf("B"), published)
        session.close { throw it }
        executor.drain()
    }

    @Test
    fun `关闭异常被报告且下次启动可重试关闭旧监听`() = runTest {
        val executor = QueuedExecutor()
        val lifecycle = McpListenerLifecycle(executor)
        val session = lifecycle.openSession()
        var stopCount = 0
        val errors = mutableListOf<Throwable>()
        session.start(
            {
                object : McpListenerLifecycle.Listener {
                    override fun start() = Unit
                    override fun stop() {
                        stopCount++
                        if (stopCount == 1) throw IllegalStateException("close failed")
                    }
                }
            },
            {},
            { _, error -> throw error },
        )
        executor.drain()
        session.close { errors.add(it) }
        executor.drain()
        var started = false
        val next = lifecycle.openSession()
        next.start({ FakeListener("next", mutableListOf()) }, { started = true }, { _, error -> throw error })
        executor.drain()
        assertEquals(1, errors.size)
        assertEquals(2, stopCount)
        assertTrue(started)
        next.close { throw it }
        executor.drain()
    }

    @Test(timeout = 5000)
    fun `监听启动被阻塞时关闭立即返回且晚到监听会被关闭`() = runTest {
        val executor = Executors.newSingleThreadExecutor()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val lifecycle = McpListenerLifecycle(executor)
        val session = lifecycle.openSession()
        var published = false
        try {
            session.start(
                create = {
                    object : McpListenerLifecycle.Listener {
                        override fun start() {
                            entered.countDown()
                            check(release.await(2, TimeUnit.SECONDS))
                        }
                        override fun stop() { closed.countDown() }
                    }
                },
                onStarted = { published = true },
                onError = { _, error -> throw error },
            )
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            session.close { throw it }
            // 若 close 同步等待 start，这里到不了 release，测试会超时失败。
            release.countDown()
            assertTrue(closed.await(2, TimeUnit.SECONDS))
            assertFalse(published)
        } finally {
            release.countDown()
            executor.shutdownNow()
        }
    }

    private class QueuedExecutor : Executor {
        private val queue = ArrayDeque<Runnable>()
        override fun execute(command: Runnable) { queue.addLast(command) }
        fun drain() {
            while (queue.isNotEmpty()) queue.removeFirst().run()
        }
    }

    private class FakeListener(
        private val name: String,
        private val events: MutableList<String>,
    ) : McpListenerLifecycle.Listener {
        override fun start() { events.add("$name:start") }
        override fun stop() { events.add("$name:stop") }
    }
}
