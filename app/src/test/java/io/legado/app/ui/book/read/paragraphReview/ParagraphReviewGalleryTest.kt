package io.legado.app.ui.book.read.paragraphReview

import io.legado.app.domain.model.ParagraphReviewItem
import org.junit.Assert.assertEquals
import org.junit.Test

class ParagraphReviewGalleryTest {
    @Test
    fun `gallery preserves displayed order and deduplicates image URLs`() {
        val inline = ParagraphReviewItem(id = "inline", imageUrl = "https://image/b")
        val root = ParagraphReviewItem(id = "root", imageUrl = "https://image/a", replies = listOf(inline))
        val state = ParagraphReviewUiState(
            items = listOf(root, ParagraphReviewItem(id = "second", imageUrl = "https://image/a")),
            replies = mapOf("root" to ParagraphRepliesState(expanded = true, items = listOf(
                inline.copy(imageUrl = "https://ignored"),
                ParagraphReviewItem(id = "loaded", imageUrl = "https://image/c"),
            ))),
        )
        assertEquals(listOf("https://image/a", "https://image/b", "https://image/c"), paragraphReviewGallery(state))
    }

    @Test
    fun `collapsed loaded replies and blank images are not gallery entries`() {
        val state = ParagraphReviewUiState(
            items = listOf(ParagraphReviewItem(id = "root", imageUrl = " ", replies = listOf(
                ParagraphReviewItem(id = "inline", imageUrl = "https://image/b"),
            ))),
            replies = mapOf("root" to ParagraphRepliesState(items = listOf(
                ParagraphReviewItem(id = "hidden", imageUrl = "https://image/c"),
            ))),
        )
        assertEquals(listOf("https://image/b"), paragraphReviewGallery(state))
    }
}
