package io.legado.app.ui.book.read.paragraphReview.components

import io.legado.app.domain.model.ParagraphReviewItem
import io.legado.app.ui.book.read.paragraphReview.ParagraphRepliesState
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewError
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewUiState
import io.legado.app.ui.book.read.paragraphReview.paragraphReviewGallery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParagraphReviewImageGridModelTest {
    private fun review(
        id: String,
        imageUrl: String? = null,
        replies: List<ParagraphReviewItem> = emptyList(),
    ) = ParagraphReviewItem(id = id, imageUrl = imageUrl, replies = replies)

    private fun withImage(
        loading: Boolean = false,
        hasMore: Boolean = true,
        error: ParagraphReviewError? = null,
    ) = ParagraphReviewUiState(
        items = listOf(review("root", "https://image/a")),
        page = 0,
        loading = loading,
        error = error,
        hasMore = hasMore,
    )

    @Test
    fun `images keep visible conversation order and omit hidden or blocked rows`() {
        val inline = review("inline", "https://image/b")
        val root = review("root", "https://image/a", replies = listOf(inline))
        // 调用方已传入屏蔽过滤后的 visible 状态；收起会话里已加载的回复仍不可见。
        val state = ParagraphReviewUiState(
            items = listOf(
                root,
                review("second", "https://image/a"),
                review("third", "https://image/d"),
                review("blank", " "),
            ),
            replies = mapOf(
                "root" to ParagraphRepliesState(
                    expanded = true,
                    items = listOf(
                        inline.copy(imageUrl = "https://image/duplicate-inline"),
                        review("loaded", "https://image/c"),
                    ),
                ),
                "third" to ParagraphRepliesState(
                    expanded = false,
                    items = listOf(review("blocked-or-collapsed", "https://image/blocked")),
                ),
            ),
            page = 0,
            hasMore = false,
        )

        val model = paragraphReviewImageGridModel(state)

        assertEquals(listOf("https://image/a", "https://image/b", "https://image/c", "https://image/d"), model.images)
        assertEquals(paragraphReviewGallery(state), model.images)
    }

    @Test
    fun `unresolved first page and first-page loading stay in loading state`() {
        for (loading in listOf(true, false)) {
            val model = paragraphReviewImageGridModel(
                ParagraphReviewUiState(page = -1, loading = loading, hasMore = true),
            )

            assertTrue(model.images.isEmpty())
            assertEquals(ParagraphReviewImageGridPhase.LOADING, model.phase)
            assertEquals(ParagraphReviewImageGridFooter.NONE, model.footer)
            assertNull(model.error)
        }
    }

    @Test
    fun `resolved empty gallery offers next page only through manual load action`() {
        val exhausted = paragraphReviewImageGridModel(
            ParagraphReviewUiState(page = 0, hasMore = false, loading = false),
        )
        val moreAvailable = paragraphReviewImageGridModel(
            ParagraphReviewUiState(page = 0, hasMore = true, loading = false),
        )

        assertEquals(ParagraphReviewImageGridPhase.EMPTY, exhausted.phase)
        assertEquals(ParagraphReviewImageGridFooter.NONE, exhausted.footer)
        assertTrue(exhausted.images.isEmpty())
        assertEquals(ParagraphReviewImageGridPhase.EMPTY, moreAvailable.phase)
        assertEquals(ParagraphReviewImageGridFooter.LOAD_MORE, moreAvailable.footer)
        assertTrue(moreAvailable.images.isEmpty())
    }

    @Test
    fun `content footer reports loading more manual next page and end`() {
        val loading = paragraphReviewImageGridModel(withImage(loading = true, hasMore = true))
        val next = paragraphReviewImageGridModel(withImage(loading = false, hasMore = true))
        val end = paragraphReviewImageGridModel(withImage(loading = false, hasMore = false))

        assertEquals(ParagraphReviewImageGridPhase.CONTENT, loading.phase)
        assertEquals(ParagraphReviewImageGridFooter.LOADING_MORE, loading.footer)
        assertEquals(ParagraphReviewImageGridPhase.CONTENT, next.phase)
        assertEquals(ParagraphReviewImageGridFooter.LOAD_MORE, next.footer)
        assertEquals(ParagraphReviewImageGridPhase.CONTENT, end.phase)
        assertEquals(ParagraphReviewImageGridFooter.END, end.footer)
        assertTrue(listOf(loading, next, end).all { it.images == listOf("https://image/a") })
    }

    @Test
    fun `first page failure is an error while existing images keep an error footer`() {
        val initial = paragraphReviewImageGridModel(
            ParagraphReviewUiState(
                page = -1,
                loading = false,
                hasMore = true,
                error = ParagraphReviewError.LOAD_FAILED,
            ),
        )
        val existing = paragraphReviewImageGridModel(withImage(error = ParagraphReviewError.LOAD_FAILED))

        assertEquals(ParagraphReviewImageGridPhase.ERROR, initial.phase)
        assertEquals(ParagraphReviewImageGridFooter.NONE, initial.footer)
        assertEquals(ParagraphReviewError.LOAD_FAILED, initial.error)
        assertTrue(initial.images.isEmpty())
        assertEquals(ParagraphReviewImageGridPhase.CONTENT, existing.phase)
        assertEquals(ParagraphReviewImageGridFooter.ERROR, existing.footer)
        assertEquals(ParagraphReviewError.LOAD_FAILED, existing.error)
        assertEquals(listOf("https://image/a"), existing.images)
    }

    @Test
    fun `invalid context stays a distinct terminal error`() {
        val model = paragraphReviewImageGridModel(
            ParagraphReviewUiState(
                page = -1,
                loading = true,
                hasMore = true,
                error = ParagraphReviewError.CONTEXT_INVALID,
            ),
        )

        assertEquals(ParagraphReviewImageGridPhase.ERROR, model.phase)
        assertEquals(ParagraphReviewImageGridFooter.NONE, model.footer)
        assertEquals(ParagraphReviewError.CONTEXT_INVALID, model.error)
        assertTrue(model.images.isEmpty())
    }

    @Test
    fun `gallery stays three columns only while every cell keeps the 48dp target`() {
        assertEquals(3, paragraphReviewImageGridColumns(320f, 48f, 6f, 3))
        assertEquals(3, paragraphReviewImageGridColumns(156f, 48f, 6f, 3))
        assertEquals(2, paragraphReviewImageGridColumns(155f, 48f, 6f, 3))
        assertEquals(2, paragraphReviewImageGridColumns(102f, 48f, 6f, 3))
        assertEquals(1, paragraphReviewImageGridColumns(101f, 48f, 6f, 3))
        assertEquals(3, paragraphReviewImageGridColumns(Float.POSITIVE_INFINITY, 48f, 6f, 3))
    }
}
