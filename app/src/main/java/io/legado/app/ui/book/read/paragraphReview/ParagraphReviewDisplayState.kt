package io.legado.app.ui.book.read.paragraphReview

import android.content.Context
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import io.legado.app.utils.defaultSharedPreferences
import io.legado.app.utils.getPrefInt

/** 只在段评正文中读取，避免改写主题或影响阅读页、昵称、徽章和操作栏的字号。 */
internal val LocalParagraphReviewDisplay = compositionLocalOf { ParagraphReviewDisplay() }

/** 一个面板共用一份显示状态，窗口在首帧测量前即可读取已保存的高度。 */
internal class ParagraphReviewDisplayState(context: Context) {
    private val preferences = context.defaultSharedPreferences
    var display by mutableStateOf(
        ParagraphReviewDisplay(
            heightPercent = context.getPrefInt(HEIGHT, ParagraphReviewDisplay.DEFAULT_HEIGHT),
            fontDelta = context.getPrefInt(FONT),
            lineDelta = context.getPrefInt(LINE),
            letterDelta = context.getPrefInt(LETTER),
            collapseLines = context.getPrefInt(COLLAPSE),
            showContinuousNavigation = preferences.getBoolean(SHOW_CONTINUOUS_NAVIGATION, true),
            showChapterOverview = preferences.getBoolean(SHOW_CHAPTER_OVERVIEW, true),
            cardSpacingDp = context.getPrefInt(CARD_SPACING, ParagraphReviewDisplay.DEFAULT_CARD_SPACING_DP),
            fontSizeSp = context.getPrefInt(FONT_SIZE_SP).takeIf { it != 0 },
        ).normalized()
    )
        private set

    /** 一次写入全部选项，恢复默认也走同一路径。 */
    fun update(value: ParagraphReviewDisplay) {
        val normalized = value.normalized()
        display = normalized
        preferences.edit {
            putInt(HEIGHT, normalized.heightPercent)
            putInt(FONT, normalized.fontDelta)
            putInt(LINE, normalized.lineDelta)
            putInt(LETTER, normalized.letterDelta)
            putInt(COLLAPSE, normalized.collapseLines)
            putBoolean(SHOW_CONTINUOUS_NAVIGATION, normalized.showContinuousNavigation)
            putBoolean(SHOW_CHAPTER_OVERVIEW, normalized.showChapterOverview)
            putInt(CARD_SPACING, normalized.cardSpacingDp)
            normalized.fontSizeSp?.let { putInt(FONT_SIZE_SP, it) } ?: remove(FONT_SIZE_SP)
        }
    }

    private companion object {
        const val HEIGHT = "paragraphReviewHeightPercent"
        const val FONT = "paragraphReviewFontDelta"
        const val LINE = "paragraphReviewLineDelta"
        const val LETTER = "paragraphReviewLetterDelta"
        const val COLLAPSE = "paragraphReviewCollapseLines"
        const val SHOW_CONTINUOUS_NAVIGATION = "paragraphReviewShowContinuousNavigation"
        const val SHOW_CHAPTER_OVERVIEW = "paragraphReviewShowChapterOverview"
        const val CARD_SPACING = "paragraphReviewCardSpacingDp"
        const val FONT_SIZE_SP = "paragraphReviewFontSizeSp"
    }
}
