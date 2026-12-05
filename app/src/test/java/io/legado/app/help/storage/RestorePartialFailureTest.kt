package io.legado.app.help.storage

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class RestorePartialFailureTest {
    @Test fun serverPasswordFailureRetainsCauseAndDoesNotRepeatSuccess() = runTest {
        val error = IllegalArgumentException("wrong servers password")
        val calls = mutableListOf<String>()
        val first = RestoreResult.run(listOf("bookshelf.json", "servers.json")) {
            calls += it
            if (it == "servers.json") throw error
        }
        assertEquals(RestoreStatus.Partial, first.status)
        assertSame(error, first.items.last().error)
        val retry = RestoreResult.run(first.retryKeys, first) { calls += it }
        assertEquals(listOf("bookshelf.json", "servers.json", "servers.json"), calls)
        assertEquals(RestoreStatus.Complete, retry.status)
    }

    @Test fun writeFailureAndCardConflictPreventComplete() = runTest {
        val error = IOException("disk full")
        val result = RestoreResult.run(listOf("config.xml", "cardSettings")) {
            if (it == "config.xml") throw error
            throw RestoreConflictException("版本冲突")
        }
        assertEquals(RestoreStatus.Failed, result.status)
        assertSame(error, result.items.first().error)
        assertEquals(RestoreItemStatus.Conflict, result.items.last().status)
        assertEquals(listOf("config.xml", "cardSettings"), result.retryKeys)
    }

    @Test fun explicitlySkippedItemsAreNotRetried() = runTest {
        val result = RestoreResult.run(listOf("bookshelf.json", "cache")) {
            if (it == "cache") throw RestoreSkippedException("用户忽略缓存")
        }
        assertEquals(RestoreStatus.Complete, result.status)
        assertEquals(RestoreItemStatus.Skipped, result.items.last().status)
        assertTrue(result.retryKeys.isEmpty())
    }

    @Test fun actualServerCipherRejectsWrongPasswordBeforeCommit() = runTest {
        val encrypted = BackupAES("correct-password").encryptBase64("[]")
        var committed = false
        val result = RestoreResult.run(listOf("bookshelf.json", "servers.json")) { key ->
            if (key == "servers.json") {
                Restore.decodeServerSettings(encrypted, BackupAES("wrong-password"))
                committed = true
            }
        }
        assertEquals(RestoreStatus.Partial, result.status)
        assertEquals(listOf("servers.json"), result.retryKeys)
        assertNotNull(result.items.last().error)
        assertFalse(committed)
    }

    @Test fun actualCardWriteFailurePreservesAppliedSnapshot() = runTest {
        val before = io.legado.app.help.config.NativeReviewCardSettings.Snapshot(revision = 12)
        var disk = before.toJson()
        val store = io.legado.app.help.config.NativeReviewCardSettings.Store(
            read = { disk },
            write = { throw IOException("disk full") },
            legacy = { error("must not migrate") },
        )
        io.mockk.mockkObject(io.legado.app.help.config.NativeReviewCardSettings)
        try {
            io.mockk.every { io.legado.app.help.config.NativeReviewCardSettings.restoreBackup(any()) } answers {
                store.restoreBackup(firstArg())
            }
            val result = RestoreResult.run(listOf("config.xml", "cardSettings")) { key ->
                if (key == "cardSettings") Restore.restoreCardSettingsPayload(before.copy(showTypes = emptySet()).toJson())
            }
            assertEquals(RestoreStatus.Partial, result.status)
            assertEquals(listOf("cardSettings"), result.retryKeys)
            assertTrue(result.items.last().error!!.message!!.contains("disk full"))
            assertEquals(before.toJson(), disk)
            assertEquals(before, store.current())
        } finally {
            io.mockk.unmockkObject(io.legado.app.help.config.NativeReviewCardSettings)
        }
    }

    @Test fun cardConflictIsReportedWithoutOverwritingCurrentSettings() = runTest {
        val current = io.legado.app.help.config.NativeReviewCardSettings.Snapshot(revision = 4)
        io.mockk.mockkObject(io.legado.app.help.config.NativeReviewCardSettings)
        try {
            io.mockk.every { io.legado.app.help.config.NativeReviewCardSettings.restoreBackup(any()) } returns
                io.legado.app.help.config.NativeReviewCardSettings.ApplyResult.Conflict(current)
            val result = RestoreResult.run(listOf("cardSettings")) {
                Restore.restoreCardSettingsPayload(current.toJson())
            }
            assertEquals(RestoreStatus.Failed, result.status)
            assertEquals(RestoreItemStatus.Conflict, result.items.single().status)
        } finally {
            io.mockk.unmockkObject(io.legado.app.help.config.NativeReviewCardSettings)
        }
    }

    @Test fun cancellationPropagates() = runTest {
        val cancellation = CancellationException("cancel")
        try {
            RestoreResult.run(listOf("servers.json")) { throw cancellation }
            fail("Cancellation must propagate")
        } catch (caught: CancellationException) {
            assertSame(cancellation, caught)
        }
    }
}
