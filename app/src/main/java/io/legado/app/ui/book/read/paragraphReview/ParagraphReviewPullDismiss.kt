package io.legado.app.ui.book.read.paragraphReview

/** Only an entire drag that began at the list top can contribute to pull-to-dismiss. */
internal class ParagraphReviewPullDismiss(private val threshold: Float) {
    private var tracking = false
    private var beganAtTop = false
    private var distance = 0f

    fun beginDrag(atTop: Boolean) {
        if (tracking) return
        tracking = true
        beganAtTop = atTop
        distance = 0f
    }

    fun scroll(consumedY: Float, remainingY: Float, atTop: Boolean) {
        if (!tracking) beginDrag(atTop)
        if (!beganAtTop) return
        if (consumedY < 0f || remainingY < 0f) {
            distance = 0f
        } else if (atTop && remainingY > 0f) {
            distance += remainingY
        }
    }

    fun release(): Boolean {
        val dismiss = tracking && beganAtTop && distance >= threshold
        reset()
        return dismiss
    }

    fun reset() {
        tracking = false
        beganAtTop = false
        distance = 0f
    }
}
