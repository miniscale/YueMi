package io.legado.app.api.controller

import io.legado.app.help.config.NativeReviewCardSettings
import org.junit.Assert.*
import org.junit.Test

class ReviewCardSettingsControllerTest {
    private class Backend(initial: String) : ReviewCardSettingsController.Backend {
        var disk = initial
        var writes = 0
        var notifications = 0
        var failWrite = false
        val store = NativeReviewCardSettings.Store(
            read = { disk },
            write = { if (failWrite) error("disk full"); disk = it; writes++ },
            legacy = { NativeReviewCardSettings.Snapshot() },
        )
        override fun retryLoad() = store.retryLoad()
        override fun loadError() = store.loadError
        override fun apply(expectedRevision: Long, draft: NativeReviewCardSettings.Snapshot) =
            store.apply(expectedRevision, draft)
        override fun notifyApplied() { notifications++ }
    }

    @Test fun getPreservesLongRevisionAndDoesNotWrite() {
        val before = NativeReviewCardSettings.Snapshot(revision = 9_007_199_254_740_993L)
        val backend = Backend(before.toJson())
        val result = ReviewCardSettingsController.Endpoint(backend).get()
        assertTrue(result.isSuccess)
        assertEquals(before, NativeReviewCardSettings.decode(result.data as String))
        assertEquals(0, backend.writes)
        assertEquals(0, backend.notifications)
    }

    @Test fun invalidInputNeverWritesOrNotifies() {
        val raw = NativeReviewCardSettings.Snapshot(revision = 7).toJson()
        listOf(null, "", "{broken", "[]", raw.replaceFirst("\"revision\":7", "\"revision\":7,\"revision\":7"),
            raw.replaceFirst("\"revision\":7", "\"revision\":-1"),
            raw.replaceFirst("godReview", "unknownType"),
            raw.replaceFirst("\"v\":1", "\"v\":1,\"webServiceToken\":\"unsafe\""),
            "x".repeat(65_537)).forEach { payload ->
            val backend = Backend(raw)
            assertFalse(ReviewCardSettingsController.Endpoint(backend).save(payload).isSuccess)
            assertEquals(raw, backend.disk)
            assertEquals(0, backend.writes)
            assertEquals(0, backend.notifications)
        }
    }

    @Test fun successfulSaveNotifiesOnceAndStaleVersionCannotOverwrite() {
        val before = NativeReviewCardSettings.Snapshot(revision = 7)
        val backend = Backend(before.toJson())
        val endpoint = ReviewCardSettingsController.Endpoint(backend)
        val draft = before.copy(showTypes = setOf("chapterSay"), convertLegacySvg = false)
        assertTrue(endpoint.save(draft.toJson()).isSuccess)
        assertEquals(draft.copy(revision = 8), NativeReviewCardSettings.decode(backend.disk))
        assertFalse(endpoint.save(before.toJson()).isSuccess)
        assertEquals(1, backend.writes)
        assertEquals(1, backend.notifications)
    }

    @Test fun writeFailureKeepsPreviousSnapshotAndDoesNotNotify() {
        val before = NativeReviewCardSettings.Snapshot(revision = 7)
        val backend = Backend(before.toJson()).apply { failWrite = true }
        val response = ReviewCardSettingsController.Endpoint(backend).save(before.toJson())
        assertFalse(response.isSuccess)
        assertTrue(response.errorMsg.contains("disk full"))
        assertEquals(before, backend.store.current())
        assertEquals(before.toJson(), backend.disk)
        assertEquals(0, backend.notifications)
    }

    @Test fun corruptSettingsAreNotExposedAsAnEditableFallback() {
        val backend = Backend("{broken")
        val endpoint = ReviewCardSettingsController.Endpoint(backend)
        assertFalse(endpoint.get().isSuccess)
        assertFalse(endpoint.save(NativeReviewCardSettings.Snapshot().toJson()).isSuccess)
        assertEquals("{broken", backend.disk)
        assertEquals(0, backend.notifications)
    }
}
