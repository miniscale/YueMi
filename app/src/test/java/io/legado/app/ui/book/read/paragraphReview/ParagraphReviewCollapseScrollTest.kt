package io.legado.app.ui.book.read.paragraphReview

import io.legado.app.domain.model.ParagraphReviewItem
import io.legado.app.domain.model.ReviewFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ParagraphReviewCollapseScrollTest {
    @Test
    fun `collapse targets root after quote and earlier flattened conversations`() {
        val state = ParagraphReviewUiState(
            quote = "quote", items = listOf(
                ParagraphReviewItem(id = "first", replies = listOf(ParagraphReviewItem(id = "preview"))),
                ParagraphReviewItem(id = "target", replyCount = 500),
            ),
            replies = mapOf("target" to ParagraphRepliesState(
                expanded = true, items = (1..500).map { ParagraphReviewItem(id = "r$it") },
            )),
        )
        val request = request(paragraphReviewListEntries(state))
        val collapsed = paragraphReviewListEntries(state.copy(
            replies = state.replies.mapValues { (_, replies) -> replies.copy(expanded = false) },
        ))

        assertEquals(3, request.targetIndex(collapsed, ReviewFilter.ALL))
        assertEquals("root:target", collapsed[3].key)
        assertEquals(6, collapsed.size)
    }

    @Test
    fun `collapse resolves the current root index when preceding rows also change`() {
        val request = request(listOf(root("first", false), root("target", true)))
        val collapsed = listOf(root("target", false))

        assertEquals(0, request.targetIndex(collapsed, ReviewFilter.ALL))
    }

    @Test
    fun `expansion and unchanged expanded state do not request scrolling`() {
        val collapsed = listOf(root("target", false))
        val expanded = listOf(root("target", true))

        assertNull(request(collapsed).targetIndex(expanded, ReviewFilter.ALL))
        assertNull(request(expanded).targetIndex(expanded, ReviewFilter.ALL))
    }

    @Test
    fun `filter change does not scroll even when the new filter contains the same root id`() {
        val request = request(listOf(root("target", true)))

        assertNull(request.targetIndex(listOf(root("target", false)), ReviewFilter.IMAGE))
    }

    @Test
    fun `removed root never falls back to another row index`() {
        val request = request(listOf(root("target", true)))

        assertNull(request.targetIndex(listOf(root("other", false)), ReviewFilter.ALL))
        assertNull(request.targetIndex(emptyList(), ReviewFilter.ALL))
    }

    @Test
    fun `stale click for missing root has no scroll target`() {
        val request = request(listOf(root("other", true)))

        assertNull(request.targetIndex(listOf(root("target", false)), ReviewFilter.ALL))
    }

    private fun request(entries: List<ParagraphReviewListEntry>) =
        ParagraphReviewCollapseScrollRequest("target", ReviewFilter.ALL, entries)

    private fun root(id: String, expanded: Boolean) = ParagraphReviewListEntry.Root(
        item = ParagraphReviewItem(id = id), expanded = expanded, hasToggle = true,
        segment = ParagraphReviewCardSegment.FIRST,
    )
}
