package io.legado.app.ui.book.read.paragraphReview

import io.legado.app.domain.model.ParagraphReviewItem
import org.junit.Assert.*
import org.junit.Test

class ReviewBlockRulesTest {
    private val rules = ReviewBlockRules(setOf("A.b"), mapOf("u" to "同名"))
    private val hidden = ParagraphReviewItem("hidden", userId = "u")
    private val visible = ParagraphReviewItem("visible", userName = "同名")

    @Test fun `stale projection cannot expose previous paragraph images or trigger prefetch`() {
        val previous = ReviewBlockProjection(ParagraphReviewUiState(items = listOf(visible), previewImage = "old"))
        val next = ParagraphReviewUiState(dataEpoch = 1, items = listOf(hidden))
        val pending = previous.forCurrentPage(next).visible
        assertTrue(pending.items.isEmpty())
        assertTrue(pending.loading)
        assertNull(pending.previewImage)
        assertEquals(1L, pending.dataEpoch)
        assertSame(previous, previous.forCurrentPage(previous.visible))
        val invalid = next.copy(error = ParagraphReviewError.CONTEXT_INVALID, items = emptyList(), hasMore = false)
        assertSame(invalid, previous.forCurrentPage(invalid).visible)
    }

    @Test fun `only affected conversations pause prefetch and blocked images leave the gallery`() {
        val root = visible.copy(replyCount = 3, imageUrl = "root")
        val filteredReply = hidden.copy(imageUrl = "hidden")
        val loaded = ParagraphRepliesState(expanded = true, items = listOf(filteredReply), page = 0)
        val raw = ParagraphReviewUiState(items = listOf(root, hidden), replies = mapOf(root.id to loaded))
        val result = rules.project(raw)
        assertTrue(result.hiddenRoots)
        assertEquals(setOf(root.id), result.manualReplies)
        assertEquals(listOf("root"), paragraphReviewGallery(result.visible))
        val restored = ReviewBlockRules().project(raw)
        assertFalse(restored.hiddenRoots)
        assertTrue(restored.manualReplies.isEmpty())
        assertEquals(listOf("root", "hidden"), paragraphReviewGallery(restored.visible))
    }

    @Test fun `match literal content and stable author id only`() {
        assertEquals(setOf("A.b"), reviewBlockKeywords(listOf(" A.b ", "a.B", " ")))
        assertTrue(rules.blocks(visible.copy(content = "含有 a.B 的正文")))
        assertTrue(rules.blocks(hidden.copy(userName = "改名")))
        assertFalse(rules.blocks(visible.copy(content = "aXb", replyToId = "u")))
        assertFalse(rules.blocks(visible.copy(userName = "A.b")))
        for (id in listOf("", "  ", "0", "NULL", "Unknown", "undefined")) {
            assertNull(reviewBlockUserId(id))
            assertFalse(ReviewBlockRules(setOf(""), mapOf(id to "x")).blocks(visible.copy(userId = id)))
        }
    }

    @Test fun `filter a whole thread without changing page counts or unblocked objects`() {
        val raw = ParagraphReviewUiState(
            items = listOf(hidden, visible), page = 3, pageKey = "next", total = 99,
            audioCount = 2, imageCount = 5, loading = true,
            replies = mapOf(hidden.id to ParagraphRepliesState(expanded = true, items = listOf(visible))),
        )
        val filtered = rules.applyTo(raw)
        assertEquals(raw.copy(items = listOf(visible), replies = emptyMap()), filtered)
        assertSame(visible, filtered.items.single())
        assertSame(raw, ReviewBlockRules().applyTo(raw))
        assertEquals(2, raw.items.size)
    }

    @Test fun `count duplicate previews once and filter cached collapsed replies`() {
        val root = ParagraphReviewItem("r", replies = listOf(hidden, visible), replyCount = 5)
        val loaded = ParagraphRepliesState(items = root.replies + hidden.copy(id = "x"), page = 1, pageKey = "p")
        val raw = ParagraphReviewUiState(items = listOf(root), replies = mapOf("r" to loaded))
        val filtered = rules.applyTo(raw)
        assertEquals(root.copy(replies = listOf(visible), replyCount = 3), filtered.items.single())
        assertEquals(loaded.copy(items = listOf(visible)), filtered.replies.getValue("r"))
        assertEquals(2, paragraphReviewListEntries(filtered).filterIsInstance<ParagraphReviewListEntry.ReplyToggle>().single().count)
        assertEquals(5, raw.items.single().replyCount)
    }

    @Test fun `blocked final replies do not leave a toggle or an empty expanded footer`() {
        val root = ParagraphReviewItem("r", replies = listOf(hidden), replyCount = 1)
        val raw = ParagraphReviewUiState(items = listOf(root))
        val final = ParagraphRepliesState(expanded = true, items = listOf(hidden), hasMore = false, page = 0)
        for (state in listOf(raw, raw.copy(replies = mapOf("r" to final)))) {
            val filtered = rules.applyTo(state)
            assertEquals(0, filtered.items.single().replyCount)
            assertEquals(listOf("root:r", "footer"), paragraphReviewListEntries(filtered).map { it.key })
        }
    }

    @Test fun `keep pagination loading and retries when the current page is entirely blocked`() {
        val root = ParagraphReviewItem("r", replyCount = 1)
        val page = ParagraphRepliesState(expanded = true, items = listOf(hidden), page = 0, pageKey = "p")
        for (replies in listOf(page, page.copy(loading = true), page.copy(error = ParagraphReviewError.LOAD_FAILED))) {
            val filtered = rules.applyTo(ParagraphReviewUiState(items = listOf(root), replies = mapOf("r" to replies)))
            assertEquals(replies.copy(items = emptyList()), filtered.replies.getValue("r"))
            assertTrue(paragraphReviewListEntries(filtered).any { it is ParagraphReviewListEntry.ReplyFooter })
        }
    }
}
