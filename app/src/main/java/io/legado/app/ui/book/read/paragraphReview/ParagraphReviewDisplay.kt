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
    val cardSpacingDp: Int = DEFAULT_CARD_SPACING_DP,
    /** 用户直接输入的主评字号；空值时沿用主题字号与旧的相对偏移。 */
    val fontSizeSp: Int? = null,
) {
    /** 备份中某一项不再支持时，其余设置仍然保留。 */
    fun normalized() = ParagraphReviewDisplay(
        heightPercent = heightPercent.takeIf { it in MIN_HEIGHT..MAX_HEIGHT } ?: DEFAULT_HEIGHT,
        fontDelta = fontDelta.takeIf { it in MIN_FONT_DELTA..MAX_FONT_DELTA } ?: 0,
        lineDelta = lineDelta.takeIf { it in MIN_LINE_DELTA..MAX_LINE_DELTA } ?: 0,
        letterDelta = letterDelta.takeIf { it in MIN_LETTER_DELTA..MAX_LETTER_DELTA } ?: 0,
        collapseLines = collapseLines.takeIf { it in MIN_COLLAPSE_LINES..MAX_COLLAPSE_LINES } ?: 0,
        showContinuousNavigation = showContinuousNavigation,
        showChapterOverview = showChapterOverview,
        cardSpacingDp = cardSpacingDp.takeIf { it in MIN_CARD_SPACING_DP..MAX_CARD_SPACING_DP }
            ?: DEFAULT_CARD_SPACING_DP,
        fontSizeSp = fontSizeSp?.takeIf { it in MIN_FONT_SIZE_SP..MAX_FONT_SIZE_SP },
    )

    fun panelHeight(availableHeight: Int) = (availableHeight * (heightPercent / 100f)).roundToInt()

    fun maxLines(expanded: Boolean) = if (expanded || collapseLines == 0) Int.MAX_VALUE else collapseLines

    /** 收起时通过排版溢出判断，展开后用实际行数判断，兼容横竖屏和字号变化。 */
    fun needsToggle(lineCount: Int, overflow: Boolean) =
        collapseLines > 0 && (overflow || lineCount > collapseLines)

    companion object {
        const val DEFAULT_HEIGHT = 80
        const val DEFAULT_CARD_SPACING_DP = 12
        const val MIN_HEIGHT = 50
        const val MAX_HEIGHT = 100
        const val MIN_FONT_DELTA = -6
        const val MAX_FONT_DELTA = 24
        const val MIN_FONT_SIZE_SP = 10
        const val MAX_FONT_SIZE_SP = 40
        const val MIN_LINE_DELTA = -2
        const val MAX_LINE_DELTA = 10
        const val MIN_LETTER_DELTA = -1
        const val MAX_LETTER_DELTA = 4
        const val MIN_COLLAPSE_LINES = 0
        const val MAX_COLLAPSE_LINES = 10
        const val MIN_CARD_SPACING_DP = 0
        const val MAX_CARD_SPACING_DP = 32
        val heights = listOf(50, 65, DEFAULT_HEIGHT, 95, 100)
        val fonts = (-6..24).toList()
        val lines = (-2..10 step 2).toList()
        val letters = (-1..4).toList()
        val cardSpacings = (0..32 step 4).toList()
        val collapseOptions = listOf(0, 3, 5, 8, 10)
    }
}
