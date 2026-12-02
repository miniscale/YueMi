package io.legado.app.ui.book.read.paragraphReview

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParagraphReviewSwipeDismissTest {
    @Test fun `only a released rightward drag at threshold dismisses`() {
        val swipe = ParagraphReviewSwipeDismiss(96f)
        swipe.drag(60f)
        assertFalse(swipe.release())
        swipe.drag(-120f)
        assertFalse(swipe.release())
        swipe.drag(40f)
        swipe.drag(56f)
        assertTrue(swipe.release())
        assertFalse(swipe.release())
    }

    @Test fun `reversing or cancellation cannot retain dismiss distance`() {
        val swipe = ParagraphReviewSwipeDismiss(96f)
        swipe.drag(120f)
        swipe.drag(-50f)
        assertFalse(swipe.release())
        swipe.drag(120f)
        swipe.reset()
        assertFalse(swipe.release())
    }
}
