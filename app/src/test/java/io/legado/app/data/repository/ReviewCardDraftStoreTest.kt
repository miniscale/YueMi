package io.legado.app.data.repository

import io.legado.app.domain.gateway.ReviewCardTestChapter
import io.legado.app.domain.model.ReviewCardSavedDraft
import org.junit.Assert.*
import org.junit.Test

class ReviewCardDraftStoreTest {
    @Test fun roundTripRetainsPrivateSourceAndEditorPosition() {
        var disk: String? = null
        val store = ReviewCardDraftStore("source-a", { disk }, { disk = it }, { disk = null })
        val draft = ReviewCardSavedDraft(chapter = ReviewCardTestChapter(chapterUrl = "chapter-a"),
            selectedKind = "authorSay", scrollY = 28, focusedField = "payload", selectionStart = 4, selectionEnd = 9)
        store.save("{\"privateHeader\":\"secret\"}", draft)
        val restored = store.restore()!!
        assertEquals(draft, restored.draft)
        assertEquals("{\"privateHeader\":\"secret\"}", restored.source)
        store.clear()
        assertNull(store.restore())
    }

    @Test fun accountFingerprintSurvivesRecoveryWithoutCredential() {
        var disk: String? = null
        val store = ReviewCardDraftStore("source-a", { disk }, { disk = it }, {})
        val fingerprint = ReviewCardAuthFingerprint.hash("session-secret")
        store.save("{}", ReviewCardSavedDraft(), fingerprint)
        assertEquals(fingerprint, store.restore()!!.authFingerprint)
        assertFalse(disk!!.contains("session-secret"))
    }

    @Test fun legacyDraftHasNoTrustedAccountIdentity() {
        var disk: String? = null
        val store = ReviewCardDraftStore("source-a", { disk }, { disk = it }, {})
        store.save("{}", ReviewCardSavedDraft())
        assertTrue(store.restore()!!.authFingerprint.isEmpty())
    }

    @Test fun anotherSourceCannotRecoverDraft() {
        var disk: String? = null
        ReviewCardDraftStore("source-a", { disk }, { disk = it }, {}).save("{}", ReviewCardSavedDraft())
        assertNull(ReviewCardDraftStore("source-b", { disk }, {}, {}).restore())
    }

    @Test fun oversizeWriteDoesNotReplaceExistingDraft() {
        var disk: String? = null
        val store = ReviewCardDraftStore("source-a", { disk }, { disk = it }, {})
        store.save("{}", ReviewCardSavedDraft())
        val before = disk
        assertThrows(IllegalArgumentException::class.java) {
            store.save("x".repeat(ReviewCardDraftStore.MAX_BYTES), ReviewCardSavedDraft())
        }
        assertEquals(before, disk)
    }

    @Test fun malformedPrivateDraftDoesNotLeakOrExecuteSource() {
        val store = ReviewCardDraftStore("source-a", { "{bad-secret" }, {}, {})
        assertNull(store.restore())
    }
}
