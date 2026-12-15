package io.legado.app.ui.book.read.paragraphReview

import io.legado.app.domain.model.ParagraphReviewItem
import org.junit.Assert.*
import org.junit.Test

class ParagraphReviewFocusTest {
    private val reply = ParagraphReviewItem("reply", isGod = true)
    private val normal = ParagraphReviewItem("a", likes = 9, replies = listOf(reply))
    private val god = ParagraphReviewItem("b", isGod = true, likes = 10)
    private val liked = ParagraphReviewItem("c", authorLiked = true, likes = 20)
    private val base = ParagraphReviewUiState(items = listOf(normal, god, liked), total = 100, page = 1)

    @Test fun `本地筛选只判断主评且保留原始顺序与总数`() {
        assertSame(base, ReviewFocus.ALL.applyTo(base))
        assertEquals(listOf(god), ReviewFocus.GOD.applyTo(base).items)
        assertEquals(listOf(liked), ReviewFocus.AUTHOR.applyTo(base).items)
        val hot = ReviewFocus.POPULAR.applyTo(base)
        assertEquals(listOf(god, liked), hot.items)
        assertEquals(100L, hot.total)
        assertTrue(hot.hasMore)
    }

    @Test fun `收起全部时能从回复和回复尾部找到对应主评`() {
        val expanded = base.copy(replies = mapOf("a" to ParagraphRepliesState(expanded = true)))
        val rows = paragraphReviewListEntries(expanded)
        assertEquals("a", rows.filterIsInstance<ParagraphReviewListEntry.Reply>().single().expandedRootId())
        assertEquals("a", rows.filterIsInstance<ParagraphReviewListEntry.ReplyFooter>().single().expandedRootId())
        assertNull(rows.last().expandedRootId())
        assertNull(paragraphReviewListEntries(base).first().expandedRootId())
    }

    @Test fun `前面多条回复移除后锚点仍落在当前会话`() {
        val state = base.copy(quote = "段落", replies = mapOf(
            "a" to ParagraphRepliesState(expanded = true, items = listOf(god, liked)),
            "b" to ParagraphRepliesState(expanded = true, items = listOf(reply)),
        ))
        val row = paragraphReviewListEntries(state).indexOfFirst { it.key == "reply:b:reply" }
        val target = requireNotNull(state.collapsedAnchor(row))
        val after = state.copy(replies = state.replies.mapValues { it.value.copy(expanded = false) })
        assertEquals("root:b", paragraphReviewListEntries(after)[target].key)
        assertNull(state.collapsedAnchor(0))
        assertNull(state.collapsedAnchor(Int.MAX_VALUE))
    }
}
