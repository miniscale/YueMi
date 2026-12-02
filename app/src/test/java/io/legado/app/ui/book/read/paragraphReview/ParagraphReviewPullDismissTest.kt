package io.legado.app.ui.book.read.paragraphReview

import org.junit.Assert.*
import org.junit.Test

class ParagraphReviewPullDismissTest {
    @Test fun `scrolling back to top does not count toward dismiss distance`() {
        val pull = ParagraphReviewPullDismiss(80f)
        pull.scroll(consumedY = 120f, remainingY = 0f, atTop = false)
        assertFalse(pull.release())
        // Reaching the top mid-drag still belongs to scrolling; even a long overshoot cannot dismiss.
        pull.beginDrag(atTop = false)
        pull.scroll(consumedY = 20f, remainingY = 100f, atTop = true)
        assertFalse(pull.release())
    }

    @Test fun `drag starting away from top cannot become dismissible mid-gesture`() {
        val pull = ParagraphReviewPullDismiss(80f)
        pull.beginDrag(atTop = false)
        pull.scroll(0f, 100f, atTop = true)
        assertFalse(pull.release())
    }

    @Test fun `only unconsumed downward pull at top can dismiss`() {
        val pull = ParagraphReviewPullDismiss(80f)
        pull.beginDrag(atTop = true)
        pull.scroll(0f, 50f, atTop = true)
        pull.scroll(0f, 35f, atTop = true)
        assertTrue(pull.release())
        assertFalse(pull.release())
    }

    @Test fun `upward movement and cancellation reset pending dismiss`() {
        val pull = ParagraphReviewPullDismiss(80f)
        pull.scroll(0f, 70f, atTop = true)
        pull.scroll(-10f, 0f, atTop = true)
        pull.scroll(0f, 20f, atTop = true)
        assertFalse(pull.release())
        pull.scroll(0f, 90f, atTop = true)
        pull.reset()
        assertFalse(pull.release())
    }
}
