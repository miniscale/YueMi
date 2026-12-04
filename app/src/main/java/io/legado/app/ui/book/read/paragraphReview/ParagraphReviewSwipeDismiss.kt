package io.legado.app.ui.book.read.paragraphReview

/** 累计有符号的横向位移，反向拖动会抵消；调用方须在开始和取消时重置，松手判定后自动清零。 */
internal class ParagraphReviewSwipeDismiss(private val threshold: Float) {
    private var distance = 0f

    fun drag(delta: Float) {
        distance += delta
    }
    /** 仅正向累计位移达到阈值时请求关闭，无论结果如何都清除本次手势状态。 */
    fun release(): Boolean {
        val dismiss = distance >= threshold
        reset()
        return dismiss
    }

    fun reset() {
        distance = 0f
    }
}
