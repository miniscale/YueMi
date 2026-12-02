package io.legado.app.help.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeReviewCardDraftsTest {
    @Test
    fun invalidTemplateTextSurvivesPrivateDraftRoundTrip() {
        val base = NativeReviewCardSettings.Snapshot(revision = 3)
        val draft = NativeReviewCardDrafts.Draft(
            base = base,
            value = base.copy(showTypes = setOf("authorSay")),
            templateText = "{ invalid template text",
            selectedType = "authorSay",
        )
        assertTrue(draft.isDirty)
        assertEquals(draft, NativeReviewCardDrafts.decode(NativeReviewCardDrafts.encode(draft)))
    }

    @Test
    fun selectingPreviewTypeAloneDoesNotCreateAnUnappliedChange() {
        val draft = NativeReviewCardDrafts.Draft(NativeReviewCardSettings.Snapshot(), selectedType = "chapterSay")
        assertFalse(draft.isDirty)
        assertEquals(draft, NativeReviewCardDrafts.decode(NativeReviewCardDrafts.encode(draft)))
    }

    @Test
    fun mismatchedDraftVersionCannotOverwriteCurrentSnapshot() {
        val base = NativeReviewCardSettings.Snapshot(revision = 1)
        val draft = NativeReviewCardDrafts.Draft(base, base.copy(revision = 2))
        assertNull(NativeReviewCardDrafts.decode(NativeReviewCardDrafts.encode(draft)))
    }

    @Test
    fun unknownPreviewTypeIsRejectedRatherThanRetargeted() {
        val draft = NativeReviewCardDrafts.Draft(NativeReviewCardSettings.Snapshot(), selectedType = "unknown")
        assertNull(NativeReviewCardDrafts.decode(NativeReviewCardDrafts.encode(draft)))
    }
}
