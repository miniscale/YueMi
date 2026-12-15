package io.legado.app.ui.book.read.page.provider

import android.text.TextPaint
import android.util.DisplayMetrics
import io.legado.app.utils.dpToPx
import io.legado.app.utils.isPad
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookSource
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.model.ReaderCardScope
import io.legado.app.ui.book.read.config.highlight.HighlightRuleRepository
import splitties.init.appCtx

/**
 * 单次章节排版的输入边界，首排和懒加载续排共用。
 *
 * 在启动任务前捕获配置与几何；画笔归本次任务所有，避免设置页原地更新共享画笔时改变测量。
 * 书源由调用方按目标书籍提供，不能借用当前阅读会话的书源。
 */
class LayoutContext private constructor(
    book: Book,
    val bookSource: BookSource?,
    val pageAnim: Int,
    val imageStyle: String?,
    val viewWidth: Int,
    val viewHeight: Int,
) {
    val paddingLeft = ChapterProvider.paddingLeft
    val paddingRight = ChapterProvider.paddingRight
    val paddingTop = ChapterProvider.paddingTop
    val titlePaint = TextPaint(ChapterProvider.titlePaint)
    val titleSubPaint = TextPaint(ChapterProvider.titleSubPaint)
    val contentPaint = TextPaint(ChapterProvider.contentPaint)
    val titlePaintTextHeight = ChapterProvider.titlePaintTextHeight
    val titleSubPaintTextHeight = ChapterProvider.titleSubPaintTextHeight
    val contentPaintTextHeight = ChapterProvider.contentPaintTextHeight
    val titlePaintFontMetrics = titlePaint.fontMetrics
    val titleSubPaintFontMetrics = titleSubPaint.fontMetrics
    val contentPaintFontMetrics = contentPaint.fontMetrics
    val titleTopSpacing = ChapterProvider.titleTopSpacing
    val titleBottomSpacing = ChapterProvider.titleBottomSpacing
    val lineSpacingExtra = ChapterProvider.lineSpacingExtra
    val titleLineSpacing = ChapterProvider.titleLineSpacing
    val paragraphSpacing = ChapterProvider.paragraphSpacing
    val visibleHeight = viewHeight - paddingTop - ChapterProvider.paddingBottom
    val doublePage = layoutDoublePage(
        AppConfig.doublePageHorizontal, viewWidth, viewHeight, appCtx.isPad, pageAnim,
    )
    val visibleWidth = (if (doublePage) viewWidth / 2 else viewWidth) - paddingLeft - paddingRight
    val endPadding = 20.dpToPx()
    val indentCharWidth = ChapterProvider.indentCharWidth
    val paragraphIndent = ReadBookConfig.paragraphIndent
    val titleMode = ReadBookConfig.titleMode
    val useZhLayout = ReadBookConfig.useZhLayout
    val allowPunctAtLineStart = ReadBookConfig.allowPunctAtLineStart
    val isMiddleTitle = titleMode == 1
    val isRightTitle = titleMode == 3
    val textFullJustify = ReadBookConfig.textFullJustify
    val textBottomJustify = ReadBookConfig.textBottomJustify
    val titleSplitMode = ReadBookConfig.titleSplitMode
    val titleSplitValue = ReadBookConfig.titleSplitValue
    val textColor = ReadBookConfig.textColor
    val bgColor = ReadBookConfig.bgMeanColor
    val layoutName = ReadBookConfig.durConfig.name
    val adaptSpecialStyle = AppConfig.adaptSpecialStyle
    val keepBlankLine = AppConfig.keepBlankLine
    val night = AppConfig.isNightTheme
    val dpProtocolEnabled = AppConfig.dpProtocolEnabled
    val forceSoftwareParagraphBubble = AppConfig.forceSoftwareParagraphBubble
    val nativeReviewSettings = ReaderCardScope.active.resolve(book)
    val highlightRules = HighlightRuleRepository.loadEnabledRules(appCtx).map { it.copy() }
    val displayMetrics = DisplayMetrics().apply { setTo(appCtx.resources.displayMetrics) }
    val density = displayMetrics.density
    val scaledDensity = displayMetrics.scaledDensity

    companion object {
        /** 调用方在开始排版前取一次输入，后续禁止重取当前会话配置。 */
        fun capture(
            book: Book,
            bookSource: BookSource?,
            pageAnim: Int,
            viewWidth: Int = ChapterProvider.viewWidth,
            viewHeight: Int = ChapterProvider.viewHeight,
        ): LayoutContext =
            LayoutContext(book, bookSource?.copy(
                ruleExplore = bookSource.ruleExplore?.copy(),
                ruleSearch = bookSource.ruleSearch?.copy(),
                ruleBookInfo = bookSource.ruleBookInfo?.copy(),
                ruleToc = bookSource.ruleToc?.copy(),
                ruleContent = bookSource.ruleContent?.copy(),
                ruleReview = bookSource.ruleReview?.copy(),
            ), pageAnim, book.getImageStyle(), viewWidth, viewHeight)
    }
}

/** 双页选择仅依赖显式输入，不保留上一次版面或翻页模式。 */
internal fun layoutDoublePage(mode: String?, width: Int, height: Int, isPad: Boolean, pageAnim: Int): Boolean =
    when (mode) {
        "1" -> true
        "2" -> width > height && pageAnim != 3
        "3" -> (width > height || isPad) && pageAnim != 3
        else -> false
    }

/** 字重事件只有刷新画笔时补重排，同一批已有重排事件则交给原入口处理。 */
internal fun layoutStyleNeedsReload(updates: Collection<Int>, initialized: Boolean): Boolean =
    initialized && 8 in updates && 5 !in updates
