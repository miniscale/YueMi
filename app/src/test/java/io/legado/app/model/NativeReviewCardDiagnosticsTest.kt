package io.legado.app.model

import io.legado.app.domain.model.ReviewCardDiagnostic
import io.legado.app.domain.model.ReviewCardResult
import org.junit.Assert.*
import org.junit.Test

class NativeReviewCardDiagnosticsTest {
    @Test fun diagnosticsCannotCrossSourceChapterOrAccount() {
        val key = NativeReviewCardDiagnostics.Key("s", "b", "c", 1, "account-rule")
        val diagnostics = listOf(ReviewCardDiagnostic("godReview", "success", 2))
        NativeReviewCardDiagnostics.publish(key, ReviewCardResult("request", emptyList(), diagnostics, "account-rule"))
        assertEquals(diagnostics, NativeReviewCardDiagnostics.latest(key))
        assertNull(NativeReviewCardDiagnostics.latest(key.copy(sourceUrl = "other")))
        assertNull(NativeReviewCardDiagnostics.latest(key.copy(chapterUrl = "other")))
        assertNull(NativeReviewCardDiagnostics.latest(key.copy(bookUrl = "other")))
        assertNull(NativeReviewCardDiagnostics.latest(key.copy(chapterIndex = 2)))
        assertNull(NativeReviewCardDiagnostics.latest(key.copy(contextFingerprint = "other")))
    }
    @Test fun mismatchedPublicationDoesNotReplaceExistingDiagnostic() {
        val key = NativeReviewCardDiagnostics.Key("s2", "b", "c", 1, "current")
        NativeReviewCardDiagnostics.publish(key, ReviewCardResult("old", emptyList(), emptyList(), "old"))
        assertNull(NativeReviewCardDiagnostics.latest(key))
    }
}
