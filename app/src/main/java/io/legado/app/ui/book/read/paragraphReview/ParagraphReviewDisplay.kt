package io.legado.app.ui.book.read.paragraphReview

import kotlin.math.roundToInt

/**
 * 段评正文在主题排版上的独立调整量（sp），保留主评和回复原有的字号层次。
 * [collapseLines] 为 0 时完整显示，不为短评额外测量行数。
 */
internal data class ParagraphReviewDisplay(
    val heightPercent: Int = DEFAULT_HEIGHT,
    val fontDelta: Int = 0,
    val lineDelta: Int = 0,
    val letterDelta: Int = 0,
    val collapseLines: Int = 0,
    val showContinuousNavigation: Boolean = true,
    val showChapterOverview: Boolean = true,
) {
    /** 备份中某一项不再支持时，其余设置仍然保留。 */
    fun normalized() = ParagraphReviewDisplay(
        heightPercent = heightPercent.takeIf { it in heights } ?: DEFAULT_HEIGHT,
        fontDelta = fontDelta.takeIf { it in fonts } ?: 0,
        lineDelta = lineDelta.takeIf { it in lines } ?: 0,
        letterDelta = letterDelta.takeIf { it in letters } ?: 0,
        collapseLines = collapseLines.takeIf { it in collapseOptions } ?: 0,
        showContinuousNavigation = showContinuousNavigation,
        showChapterOverview = showChapterOverview,
    )

    fun panelHeight(availableHeight: Int) = (availableHeight * (heightPercent / 100f)).roundToInt()

    fun maxLines(expanded: Boolean) = if (expanded || collapseLines == 0) Int.MAX_VALUE else collapseLines

    /** 收起时通过排版溢出判断，展开后用实际行数判断，兼容横竖屏和字号变化。 */
    fun needsToggle(lineCount: Int, overflow: Boolean) =
        collapseLines > 0 && (overflow || lineCount > collapseLines)

    companion object {
        const val DEFAULT_HEIGHT = 80
        val heights = listOf(50, 65, DEFAULT_HEIGHT, 95, 100)
        val fonts = (-2..10).toList()
        val lines = (-2..10 step 2).toList()
        val letters = (-1..4).toList()
        val collapseOptions = listOf(0, 3, 5, 8, 10)
    }
}
