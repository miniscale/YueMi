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
        ).normalized()
    )
        private set

    /** 一次写入全部选项，恢复默认也走同一路径。 */
    fun update(value: ParagraphReviewDisplay) {
        display = value.normalized()
        preferences.edit {
            putInt(HEIGHT, display.heightPercent)
            putInt(FONT, display.fontDelta)
            putInt(LINE, display.lineDelta)
            putInt(LETTER, display.letterDelta)
            putInt(COLLAPSE, display.collapseLines)
        }
    }

    private companion object {
        const val HEIGHT = "paragraphReviewHeightPercent"
        const val FONT = "paragraphReviewFontDelta"
        const val LINE = "paragraphReviewLineDelta"
        const val LETTER = "paragraphReviewLetterDelta"
        const val COLLAPSE = "paragraphReviewCollapseLines"
    }
}
