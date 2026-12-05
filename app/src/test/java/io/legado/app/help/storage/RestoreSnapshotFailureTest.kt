package io.legado.app.help.storage

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException

class RestoreSnapshotFailureTest {
    private fun session() = RestoreSession("source", "digest", setOf("bookshelf.json"), RestorePolicy.Merge, snapshotRequired = true)

    @Test fun exceptionNullAndInvalidSnapshotStopBeforeOverwrite() = runTest {
        val disk = IOException("disk full")
        for (create in listOf<suspend () -> File?>({ throw disk }, { null }, { File("missing.zip") })) {
            var overwritten = false
            val guard = RestoreSnapshotGuard.prepare(session(), create) { false }
            if (guard.failure == null) overwritten = true
            assertFalse(overwritten)
            val result = RestoreResult(listOf(requireNotNull(guard.failure)), guard.session)
            assertEquals(RestoreStatus.Failed, result.status)
            assertEquals(listOf("preRestoreSnapshot"), result.retryKeys)
        }
    }

    @Test fun failedSnapshotRetryCreatesProtectionBeforeRestoring() = runTest {
        val failed = RestoreSnapshotGuard.prepare(session(), { null }) { true }
        val snapshot = File("original.zip")
        val retry = RestoreSnapshotGuard.prepare(failed.session, { snapshot }) { true }
        assertNull(retry.failure)
        assertEquals(snapshot.absolutePath, retry.session.snapshotPath)
    }

    @Test fun retryPreservesOriginalSnapshotAndRejectsMissingProtection() = runTest {
        val snapshot = File("original.zip")
        val original = RestoreSnapshotGuard.prepare(session(), { snapshot }) { true }
        val retry = RestoreSnapshotGuard.prepare(original.session, { error("must not replace") }) { true }
        assertEquals(original.session, retry.session)
        val missing = RestoreSnapshotGuard.prepare(retry.session, { error("must not replace") }) { false }
        assertNotNull(missing.failure)
    }

    @Test fun cancellationPropagates() = runTest {
        val cancellation = CancellationException("cancel")
        try {
            RestoreSnapshotGuard.prepare(session(), { throw cancellation }) { true }
            fail("Cancellation must propagate")
        } catch (caught: CancellationException) {
            assertSame(cancellation, caught)
        }
    }
}
