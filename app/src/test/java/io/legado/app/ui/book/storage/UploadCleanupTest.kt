package io.legado.app.ui.book.storage

import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.assertFalse
import org.junit.Test

class UploadCleanupTest {
    @Test fun cancellationRemovesTemporaryPackage() = runTest {
        val file = File.createTempFile("upload", ".zip")
        val started = CompletableDeferred<Unit>()
        val job = launch { withUploadFile({ file }) { started.complete(Unit); awaitCancellation() } }
        started.await()
        job.cancelAndJoin()
        assertFalse(file.exists())
    }
}
