package io.legado.app.ui.book.read.paragraphReview

import io.legado.app.domain.model.ParagraphReviewItem
import org.junit.Assert.*
import org.junit.Test

class ParagraphReviewPresentationTest {
    @Test fun `reported zero must not hide actual inline replies`() {
        val root = ParagraphReviewItem(id = "root", replyCount = 0, replies = listOf(item("a"), item("b")))
        assertEquals(2, presentedReplyCount(root, null))
        assertEquals(listOf("a", "b"), visibleParagraphReplies(root, null).map { it.id })
    }

    @Test fun `expanded rows use independently loaded replies while collapse restores preview`() {
        val root = ParagraphReviewItem(id = "root", replyCount = 10, replies = listOf(item("a")))
        val replies = ParagraphRepliesState(expanded = true, items = listOf(item("a"), item("b")))
        assertEquals(listOf("a", "b"), visibleParagraphReplies(root, replies).map { it.id })
        assertEquals(listOf("a"), visibleParagraphReplies(root, replies.copy(expanded = false)).map { it.id })
        assertEquals(10, presentedReplyCount(root, replies))
    }

    @Test fun `preview and loaded duplicates cannot produce repeated lazy keys`() {
        val root = ParagraphReviewItem(id = "root", replies = listOf(item("a"), item("a")))
        assertEquals(1, visibleParagraphReplies(root, null).size)
        assertEquals(1, presentedReplyCount(root, null))
    }

    @Test fun `expanded preview and loaded replies count the distinct visible union`() {
        val root = ParagraphReviewItem(id = "root", replies = listOf(item("a"), item("b")))
        val replies = ParagraphRepliesState(expanded = true, items = listOf(item("c"), item("d")))
        assertEquals(4, presentedReplyCount(root, replies))
        assertEquals(listOf("a", "b", "c", "d"), visibleParagraphReplies(root, replies).map { it.id })
    }

    @Test fun `reply quote retains root author just like the original HTML`() {
        val root = ParagraphReviewItem(id = "root-comment", userName = "root", userId = "u1")
        assertEquals("root", paragraphReplyTarget(item("r").copy(replyToName = root.userName, replyToId = root.userId)))
        assertEquals("other", paragraphReplyTarget(item("r").copy(replyToName = "other", replyToId = "u2")))
        assertNull(paragraphReplyTarget(item("r")))
    }

    @Test fun `metadata preserves time and location without synthetic missing fields`() {
        assertEquals(listOf("03月13日 15:37:31", "贵州"), paragraphMetadata(item("r").copy(createdAt = "03月13日 15:37:31", location = "贵州")))
        assertEquals(emptyList<String>(), paragraphMetadata(item("r")))
    }

    @Test fun `media ratio preserves real shapes while the view bounds oversized resources`() {
        assertEquals(2f, requireNotNull(paragraphMediaRatio(800, 400)), 0.001f)
        assertEquals(0.5f, requireNotNull(paragraphMediaRatio(400, 800)), 0.001f)
        assertEquals(0.001f, requireNotNull(paragraphMediaRatio(10, 10000)), 0.00001f)
        assertEquals(1000f, requireNotNull(paragraphMediaRatio(10000, 10)), 0.001f)
        assertNull(paragraphMediaRatio(0, 100))
        assertNull(paragraphMediaRatio(100, -1))
    }

    @Test fun `expanded loading retains inline preview and count includes unseen cached replies`() {
        val root = item("root").copy(replyCount = -1, replies = listOf(item("a")))
        val loading = ParagraphRepliesState(expanded = true, loading = true)
        assertEquals(listOf("a"), visibleParagraphReplies(root, loading).map { it.id })
        assertEquals(2, presentedReplyCount(root, loading.copy(items = listOf(item("a"), item("b")))))
    }

    @Test fun `reply target retains the supplied name when user identity is unavailable`() {
        assertEquals("Root", paragraphReplyTarget(item("r").copy(replyToName = " Root ")))
        assertEquals("Root", paragraphReplyTarget(item("r").copy(replyToName = "Root", replyToId = "u2")))
    }

    @Test fun `reply to self is omitted using user ids rather than comment ids`() {
        val reply = item("comment-2").copy(userId = "user-2", replyToName = "Self", replyToId = "user-2")
        assertNull(paragraphReplyTarget(reply))
        assertEquals("Self", paragraphReplyTarget(reply.copy(replyToId = "comment-2")))
    }

    @Test fun `metadata trims blanks and does not invent an unknown floor`() {
        assertEquals(listOf("time", "place"), paragraphMetadata(item("r").copy(createdAt = " time ", location = " place ")))
        assertEquals(emptyList<String>(), paragraphMetadata(item("r").copy(createdAt = " ", location = " ")))
    }

    private fun item(id: String) = ParagraphReviewItem(id = id)
}
