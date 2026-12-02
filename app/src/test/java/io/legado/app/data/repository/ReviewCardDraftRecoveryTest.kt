package io.legado.app.data.repository

import io.legado.app.domain.gateway.ReviewCardTestChapter
import io.legado.app.domain.model.ReviewCardSavedDraft
import io.legado.app.domain.model.ReviewCardRules
import io.legado.app.domain.model.ReviewCardTypeRule
import org.junit.Assert.*
import org.junit.Test

class ReviewCardDraftRecoveryTest {
    private val initial = ReviewCardSavedDraft(chapter = ReviewCardTestChapter(
        bookUrl = "book:original", chapterUrl = "chapter:reading-intent", chapterName = "Original"))
    private val saved = ReviewCardSavedDraft(
        rules = ReviewCardRules(types = mapOf("chapterSay" to ReviewCardTypeRule(provider = "rule", listRule = "rows", payloadRule = "json"))),
        chapter = ReviewCardTestChapter(bookUrl = "book:manual", chapterUrl = "chapter:manual", chapterName = "Manual", chapterIndex = 7,
            body = "captured response", paragraphCount = 3, useCapturedResponse = true),
        selectedKind = "chapterSay", scrollY = 83, focusedField = "body", selectionStart = 4, selectionEnd = 8)

    @Test fun privateRoundTripWinsOverOriginalReadingIntentAfterProcessRecreation() {
        var raw: String? = null
        val store = ReviewCardDraftStore("source", read = { raw }, write = { raw = it }, delete = { raw = null })
        store.save("source snapshot", saved)
        val fromPrivateFile = store.restore()!!.draft
        val result = ReviewCardSavedDraft.recover(initial, fromPrivateFile)
        assertEquals(saved, result)
        assertEquals("chapter:manual", result.chapter.chapterUrl)
        assertEquals("captured response", result.chapter.body)
        assertTrue(result.chapter.useCapturedResponse)
    }

    @Test fun freshSessionUsesInitialReadingContext() {
        assertSame(initial, ReviewCardSavedDraft.recover(initial, null))
    }

    @Test fun explicitNewContextReplacesOnlyTestContext() {
        val newContext = initial.chapter.copy(chapterUrl = "chapter:explicit")
        val result = ReviewCardSavedDraft.recover(initial, saved, newContext)
        assertEquals(saved.copy(chapter = newContext), result)
        assertEquals(saved.rules, result.rules)
        assertEquals(saved.scrollY, result.scrollY)
    }

    @Test fun recoveryDoesNotClearSourceConflictOrEditorPosition() {
        val conflict = saved.copy(sourceChanged = true)
        assertEquals(conflict, ReviewCardSavedDraft.recover(initial, conflict))
    }
}
