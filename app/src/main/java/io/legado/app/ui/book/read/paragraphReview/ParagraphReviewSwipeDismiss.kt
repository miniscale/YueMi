package io.legado.app.ui.book.read.paragraphReview

/** Tracks signed horizontal travel; reversal, cancellation and release cannot leak into another drag. */
internal class ParagraphReviewSwipeDismiss(private val threshold: Float) {
    private var distance = 0f

    fun drag(delta: Float) {
        distance += delta
    }

    fun release(): Boolean {
        val dismiss = distance >= threshold
        reset()
        return dismiss
    }

    fun reset() {
        distance = 0f
    }
}
