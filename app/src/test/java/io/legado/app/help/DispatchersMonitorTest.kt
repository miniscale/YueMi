package io.legado.app.help

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Delay
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.coroutines.CoroutineContext

@OptIn(ExperimentalCoroutinesApi::class, InternalCoroutinesApi::class)
class DispatchersMonitorTest {
    @Test
    fun `blocked dispatcher retains one probe across repeated timeouts`() = runTest {
        val target = QueuedDispatcher(StandardTestDispatcher(testScheduler))
        var timeouts = 0
        val monitor = launch { monitorDispatcher(target) { timeouts++ } }
        runCurrent()
        advanceTimeBy(25_001)
        runCurrent()

        try {
            assertEquals(5, timeouts)
            assertEquals("调度器堵塞时不能堆积探针", 1, target.pending.size)
        } finally {
            monitor.cancel()
            target.runPending()
            runCurrent()
        }
    }

    @Test
    fun `responsive dispatcher starts the next probe without reporting a timeout`() = runTest {
        val target = QueuedDispatcher(StandardTestDispatcher(testScheduler))
        var timeouts = 0
        val monitor = launch { monitorDispatcher(target) { timeouts++ } }
        runCurrent()
        target.runPending()
        advanceTimeBy(3_001)
        target.runPending()
        runCurrent()
        try {
            assertEquals(0, timeouts)
            assertEquals(1, target.pending.size)
        } finally {
            monitor.cancel()
            target.runPending()
            runCurrent()
        }
    }

    @Test
    fun `blocked probe resumes normal monitoring after dispatcher recovers`() = runTest {
        val target = QueuedDispatcher(StandardTestDispatcher(testScheduler))
        var timeouts = 0
        val monitor = launch { monitorDispatcher(target) { timeouts++ } }
        runCurrent()
        advanceTimeBy(10_001)
        runCurrent()
        assertEquals(2, timeouts)

        target.runPending()
        advanceTimeBy(3_001)
        target.runPending()
        runCurrent()
        try {
            assertEquals(2, timeouts)
            assertEquals("恢复后只启动下一轮的单个探针", 1, target.pending.size)
        } finally {
            monitor.cancel()
            target.runPending()
            runCurrent()
        }
    }

    private class QueuedDispatcher(testDispatcher: TestDispatcher) : CoroutineDispatcher(), Delay by testDispatcher {
        val pending = ArrayDeque<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            pending.addLast(block)
        }

        fun runPending() {
            while (pending.isNotEmpty()) pending.removeFirst().run()
        }
    }
}
