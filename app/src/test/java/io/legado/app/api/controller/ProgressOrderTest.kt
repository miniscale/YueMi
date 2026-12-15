package io.legado.app.api.controller

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class ProgressOrderTest {
    @Test fun lateUploadCannotUndoRewind() = runTest {
        val paused = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val uploads = mutableListOf<Int>()
        launch { ProgressOrder.save("A", "B") { paused.complete(Unit); resume.await(); uploads.add(4) } }
        paused.await()
        launch { ProgressOrder.save("A", "B") { uploads.add(1) } }
        resume.complete(Unit)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf(4, 1), uploads)
    }
}
