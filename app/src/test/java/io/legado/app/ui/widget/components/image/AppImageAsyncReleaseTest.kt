package io.legado.app.ui.widget.components.image

import java.io.File
import java.util.concurrent.Executor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class AppImageAsyncReleaseTest {
    @Test fun `closing submissions does not wait and drain includes queued work`() = runTest {
        val queued = ArrayDeque<Runnable>()
        val tasks = AppImageTaskGate(Executor { queued.addLast(it) })
        var reads = 0
        tasks.execute { reads++ }
        tasks.execute { reads++ }
        tasks.close()
        tasks.close()
        tasks.execute { fail("Late native task must not run") }
        assertEquals(0, reads)
        val drain = launch { tasks.awaitDrained() }
        runCurrent()
        assertFalse(drain.isCompleted)
        queued.removeFirst().run()
        runCurrent()
        assertFalse(drain.isCompleted)
        queued.removeFirst().run()
        drain.join()
        assertEquals(2, reads)
    }

    @Test fun `failed task still completes drain`() = runTest {
        val queued = ArrayDeque<Runnable>()
        val tasks = AppImageTaskGate(Executor { queued.addLast(it) })
        tasks.execute { error("decode") }
        tasks.close()
        try { queued.removeFirst().run() } catch (_: IllegalStateException) { }
        tasks.awaitDrained()
    }

    @Test fun `rejected executor submission does not strand a reader lease`() = runTest {
        val tasks = AppImageTaskGate(Executor { throw java.util.concurrent.RejectedExecutionException() })
        try { tasks.execute { fail("Rejected task") } } catch (_: java.util.concurrent.RejectedExecutionException) { }
        tasks.close()
        tasks.awaitDrained()
        tasks.awaitDrained()
    }

    @Test fun `cancelled loader keeps lease through suspending reader cleanup`() = runTest {
        val events = mutableListOf<String>()
        val drain = CompletableDeferred<Unit>()
        val detached = CompletableDeferred<Unit>()
        val lease = ImagePreviewFileLease(File("old-original")) { events += "file" }
        val loader = launch {
            try {
                withImagePreviewLease(lease, {
                    events += "detach"
                    detached.complete(Unit)
                    drain.await()
                    events += "recycle"
                }) { awaitCancellation() }
            } finally { events += "request" }
        }
        runCurrent()
        loader.cancel()
        detached.await()
        assertEquals(listOf("detach"), events)
        assertFalse(loader.isCompleted)
        drain.complete(Unit)
        loader.join()
        assertEquals(listOf("detach", "recycle", "file", "request"), events)
    }
}
