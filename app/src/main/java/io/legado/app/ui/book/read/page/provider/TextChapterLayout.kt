package io.legado.app.ui.book.read.page.provider

import android.graphics.Paint
import android.text.Layout
import android.text.Spannable
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.ForegroundColorSpan
import android.text.style.ImageSpan
import android.text.style.RelativeSizeSpan
import android.text.style.ReplacementSpan
import android.text.style.URLSpan
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.constant.PageAnim
import io.legado.app.data.entities.BaseSource
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.book.BookContent
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ChapterTitleSplitter
import io.legado.app.help.book.isEpub
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.model.ImageProvider
import io.legado.app.model.NativeReviewCard
import io.legado.app.model.NativeReviewAvatarCache
import io.legado.app.model.NativeReviewCardRenderer
import io.legado.app.model.NativeReviewCardDisplayPolicy
import io.legado.app.model.ParagraphBubbleTemplate
import io.legado.app.model.NativeReviewCardHtml
import io.legado.app.model.ParagraphBubbleRenderer
import io.legado.app.model.ReaderVideo
import io.legado.app.model.ReaderVideoParser
import io.legado.app.ui.book.read.page.entities.TextChapter
import io.legado.app.ui.book.read.page.entities.TextLine
import io.legado.app.ui.book.read.page.entities.TextPage
import io.legado.app.ui.book.read.page.entities.column.ImageColumn
import io.legado.app.ui.book.read.page.entities.column.TextColumn
import io.legado.app.ui.book.read.page.entities.column.VideoColumn
import io.legado.app.utils.fastSum
import io.legado.app.utils.getTextWidthsCompat
import io.legado.app.utils.splitNotBlank
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.LinkedList
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt
import android.util.Size
import android.util.Base64
import android.net.Uri
import androidx.core.text.HtmlCompat
import io.legado.app.constant.AppPattern.noWordCountRegex
import io.legado.app.data.appDb
import io.legado.app.ui.book.read.page.entities.TextLine.Companion.atLeastApi28
import io.legado.app.ui.book.read.page.entities.column.TextHtmlColumn
import io.legado.app.ui.book.read.page.provider.ChapterProvider.reviewStr
import io.legado.app.ui.book.read.page.provider.ChapterProvider.srcReplaceStr
import io.legado.app.ui.book.read.page.provider.ChapterProvider.srcReplaceChar
import io.legado.app.ui.book.read.page.provider.ChapterProvider.srcReplacementChar
import io.legado.app.utils.StringUtils
import androidx.core.text.parseAsHtml
import io.legado.app.help.TextViewTagHandler
import io.legado.app.help.TextViewTagHandler.Companion.HR_PLACE_CHAR
import io.legado.app.help.TextViewTagHandler.Companion.HR_PLACE_STR
import io.legado.app.model.analyzeRule.AnalyzeRule
import io.legado.app.model.analyzeRule.AnalyzeUrl.Companion.paramPattern
import io.legado.app.ui.book.read.page.entities.column.BaseColumn
import io.legado.app.ui.book.read.page.entities.column.TextBaseColumn
import io.legado.app.ui.book.read.config.highlight.HighlightRule
import io.legado.app.ui.book.read.config.highlight.HighlightRuleStyle
import io.legado.app.ui.book.read.page.provider.ChapterProvider.reviewChar
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import io.legado.app.model.analyzeRule.AnalyzeRule.Companion.setChapter
import io.legado.app.model.analyzeRule.AnalyzeRule.Companion.setCoroutineContext

// 段评动作优先级与原生卡片、内联图片一致，避免只有 pclick 的图片落入普通预览。
internal fun readerImageClick(options: Map<String, String>): String? =
    options["pclick"]?.takeIf { it.isNotBlank() }
        ?: options["click"]?.takeIf { it.isNotBlank() }

/**
 * 章节文本排版器。
 *
 * 负责把章节内容、HTML 样式、链接、搜索状态和高亮规则转换成 TextPage/TextLine；
 * 高亮规则在这里完成正则匹配和 Span 标记，最终样式绘制交给 TextLine。
 */
class TextChapterLayout(
    val scope: CoroutineScope,
    private val textChapter: TextChapter,
    private val textPages: ArrayList<TextPage>,
    private val book: Book,
    bookContent: BookContent,
    private val layoutContext: LayoutContext,
) {

    @Volatile
    private var listener: LayoutProgressListener? = textChapter

    private val paddingLeft = layoutContext.paddingLeft
    private val paddingRight = layoutContext.paddingRight
    private val paddingTop = layoutContext.paddingTop

    private val titlePaint = layoutContext.titlePaint
    private val titlePaintTextHeight = layoutContext.titlePaintTextHeight
    private val titlePaintFontMetrics = layoutContext.titlePaintFontMetrics
    // 首排与续排都使用本任务的次标题画笔。
    private val titleSubPaint = layoutContext.titleSubPaint
    private val titleSubPaintTextHeight = layoutContext.titleSubPaintTextHeight
    private val titleSubPaintFontMetrics = layoutContext.titleSubPaintFontMetrics

    private val contentPaint = layoutContext.contentPaint
    private val nativeReviewSettings = layoutContext.nativeReviewSettings
    private val reviewCharWidth by lazy { contentPaint.measureText(srcReplaceStr) * 1.5556f }

    // 高亮规则字体测宽专用画笔，参数在每次使用前按当前排版画笔设置
    private val highlightFontPaint = TextPaint().apply { isAntiAlias = true }
    private val contentPaintTextHeight = layoutContext.contentPaintTextHeight
    private val contentPaintFontMetrics = layoutContext.contentPaintFontMetrics

    private val titleTopSpacing = layoutContext.titleTopSpacing
    private val titleBottomSpacing = layoutContext.titleBottomSpacing
    private val lineSpacingExtra = layoutContext.lineSpacingExtra
    private val titleLineSpacing = layoutContext.titleLineSpacing
    private val paragraphSpacing = layoutContext.paragraphSpacing

    /** 九宫格适配方式的取值（与 HighlightRule.bgImageFit / TextLine.drawNineSlice 口径一致） */
    private val bgImageFitNine = 3

    /** 九宫格"强制"策略需要从列末尾扣掉的宽度（见 [computeNeighborPush]），按段落排版时写入 */
    private var columnTrimEnd: FloatArray? = null

    /**
     * HTML 段落的命中字距（px）：命中段首字符的左侧留白与尾字符的右侧留白。
     *
     * StaticLayout 已把留白算进推进宽度，列坐标取的是布局坐标，所以要把它从列范围里剥掉：
     * 首字符列右移留白量、尾字符列左收留白量，背景才不会被留白撑宽（见 [setTypeHtml]）。
     */
    private var matchSpacingBefore: FloatArray? = null
    private var matchSpacingAfter: FloatArray? = null

    /**
     * 九宫格"强制"策略在**段首带缩进**时给缩进额外让出的宽度（见 [computeNeighborPush]）。
     *
     * 两端对齐时首行缩进是用固定宽度的占位列重建的（见 [addCharsToLineFirst]），读不到宽度数组里
     * 那份加宽，所以单独带一份过来补在最后一个缩进列上。
     */
    private var columnIndentExtra: Float = 0f

    private val visibleHeight = layoutContext.visibleHeight
    private val visibleWidth = layoutContext.visibleWidth

    private val viewWidth = layoutContext.viewWidth
    private val doublePage = layoutContext.doublePage
    private val indentCharWidth = layoutContext.indentCharWidth
    private val stringBuilder = StringBuilder()

    private val paragraphIndent = layoutContext.paragraphIndent
    private val titleMode = layoutContext.titleMode
    private val useZhLayout = layoutContext.useZhLayout
    private val allowPunctAtLineStart = layoutContext.allowPunctAtLineStart
    private val isMiddleTitle = layoutContext.isMiddleTitle
    private val isRightTitle = layoutContext.isRightTitle
    private val textFullJustify = layoutContext.textFullJustify
    private val adaptSpecialStyle = layoutContext.adaptSpecialStyle

    // 保留空行：ContentProcessor 会为空行放进空段落，这里给它一个等高的空行
    private val keepBlankLine = layoutContext.keepBlankLine
    private val pageAnim = layoutContext.pageAnim
    private val compiledHighlightRules by lazy {
        layoutContext.highlightRules.mapNotNull { rule ->
            kotlin.runCatching {
                CompiledHighlightRule(
                    rule = rule,
                    regex = rule.toRegex(),
                )
            }.getOrNull()
        }
    }

    private var pendingTextPage = TextPage()

    private val bookChapter inline get() = textChapter.chapter
    // EPUB 的媒体路径已经按 XHTML 资源基址解析，不能再次拼接章节目录。
    private val videoBaseUrl by lazy { if (book.isEpub) null else bookChapter.getAbsoluteURL() }
    private val displayTitle inline get() = textChapter.title
    private val chaptersSize inline get() = textChapter.chaptersSize

    private var durY = 0f
    private var absStartX = paddingLeft
    private var floatArray = FloatArray(128)
    private val appendMutex = Mutex()
    private val initialLayoutCompleted = CompletableDeferred<Unit>()
    private val appendJobs = ConcurrentHashMap.newKeySet<Job>()
    @Volatile
    private var isCancelled = false
    private val job: Coroutine<*>

    var exception: Throwable? = null

    var channel = Channel<TextPage>(Channel.UNLIMITED)

    init {
        job = Coroutine.async(
            scope,
            start = CoroutineStart.LAZY,
            executeContext = IO,
        ) {
            launch {
                val bookSource = layoutContext.bookSource ?: return@launch
                BookHelp.saveImages(bookSource, book, bookChapter, bookContent.toString())
            }
            getTextChapter(book, bookChapter, displayTitle, bookContent)
        }.onError {
            initialLayoutCompleted.completeExceptionally(it)
            exception = it
            onException(it)
        }.onCancel {
            initialLayoutCompleted.cancel()
            channel.cancel()
        }.onFinally {
            initialLayoutCompleted.complete(Unit)
        }
        job.start()
    }

    fun cancel() {
        isCancelled = true
        initialLayoutCompleted.cancel()
        appendJobs.forEach { it.cancel() }
        job.cancel()
        listener = null
    }

    /** 续排等待首排结束；完成全部状态更新后才确认消费，取消不确认。 */
    fun appendContent(newContents: List<String>, onComplete: (Throwable?) -> Unit = {}) {
        if (isCancelled) return
        if (newContents.isEmpty()) {
            onComplete(null)
            return
        }

        val appendJob = scope.launch(IO, start = CoroutineStart.LAZY) {
            val failure = try {
                initialLayoutCompleted.await()
                appendMutex.withLock {
                    currentCoroutineContext().ensureActive()
                    appendContentInternal(newContents)
                }
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.put("追加内容失败: ${e.localizedMessage}", e)
                e
            }
            onComplete(failure)
        }
        appendJobs.add(appendJob)
        appendJob.invokeOnCompletion { appendJobs.remove(appendJob) }
        if (isCancelled) appendJob.cancel() else appendJob.start()
    }

    private suspend fun appendContentInternal(newContents: List<String>) {
        val processedContents = splitReaderVideoBlocks(preprocessBubbleJs(newContents), videoBaseUrl, adaptSpecialStyle)
        val imageStyle = layoutContext.imageStyle
        val isTextImageStyle = imageStyle.equals(Book.imgStyleText, true)
        val bodyHighlightStyles = buildBodyHighlightStyles(processedContents)

        // 续排逻辑：如果最后一页没排满，摘回来继续排
        if (textPages.isNotEmpty()) {
            val lastPage = textPages.last()
            val lastLine = lastPage.lines.lastOrNull()
            if (lastLine != null && !lastLine.isParagraphEnd) {
                // 最后一行不是段落结尾，说明页面没排满，摘回来续排
                AppLog.putReaderDebug("懒加载排版: 最后一页未排满，摘回续排，当前页行数=${lastPage.lines.size}")
                pendingTextPage = lastPage
                pendingTextPage.isResumed = true
                textPages.removeAt(textPages.lastIndex)
                // 恢复排版状态
                durY = lastLine.lineBottom
                stringBuilder.clear()
                // 重建 stringBuilder 内容（从该页第一行开始）
                for (line in lastPage.lines) {
                    stringBuilder.append(line.text)
                    if (line.isParagraphEnd) stringBuilder.append("\n")
                }
            } else if (lastLine != null && lastLine.isParagraphEnd && lastPage.height < visibleHeight) {
                // 段落结束了但页面还有空间，也摘回来续排
                AppLog.putReaderDebug("懒加载排版: 最后一页有剩余空间，摘回续排，当前高度=${lastPage.height}, 可视高度=$visibleHeight")
                pendingTextPage = lastPage
                textPages.removeAt(textPages.lastIndex)
                durY = lastPage.height
                stringBuilder.clear()
                for (line in lastPage.lines) {
                    stringBuilder.append(line.text)
                    if (line.isParagraphEnd) stringBuilder.append("\n")
                }
            }
        }

        layoutBodyContents(
            contents = processedContents,
            imageStyle = imageStyle,
            isTextImageStyle = isTextImageStyle,
            bodyHighlightStyles = bodyHighlightStyles,
            breakPageAfterImage = true,
        )

        val textPage = pendingTextPage
        val endPadding = layoutContext.endPadding
        val durYPadding = durY + endPadding
        if (textPage.height < durYPadding) {
            textPage.height = durYPadding
        } else {
            textPage.height += endPadding
        }
        textPage.text = stringBuilder.toString()
        currentCoroutineContext().ensureActive()
        onPageCompleted()

        pendingTextPage = TextPage()
        stringBuilder.clear()
        durY = 0f
        absStartX = paddingLeft
    }

    /**
     * 正文段落排版主循环，首次排版与懒加载续排共用。
     *
     * @param breakPageAfterImage 大图之后是否强制换页：首排仅在单图模式下换页，续排始终换页（沿用既有行为）
     * @return 本次排版的正文字数
     */
    private suspend fun layoutBodyContents(
        contents: List<String>,
        imageStyle: String?,
        isTextImageStyle: Boolean,
        bodyHighlightStyles: BodyHighlightStyles,
        breakPageAfterImage: Boolean,
    ): Int {
        val sb = StringBuffer()
        var isSetTypedImage = false
        var wordCount = 0
        val lastContentIndex = lastReaderVideoContentIndex(contents, adaptSpecialStyle, keepBlankLine)
        for ((contentIndex, content) in contents.withIndex()) {
            currentCoroutineContext().ensureActive()
            val video = ReaderVideoParser.parse(content, videoBaseUrl)
            if (video != null) {
                val terminal = contentIndex == lastContentIndex
                setTypeVideo(video, terminal)
                pendingTextPage.lines.lastOrNull()?.isParagraphEnd = true
                stringBuilder.finishParagraphText()
                isSetTypedImage = false
                // 已把尾部空白分配给视频，不能再将空段落挤到下一页。
                if (terminal) break
                continue
            }
            if (adaptSpecialStyle) {
                val text = content.trim()
                if (text == "[newpage]") {
                    prepareNextPageIfNeed()
                    continue
                } else if (text.startsWith("<usehtml>")) {
                    val endInt = text.lastIndexOf("<")
                    if (endInt > 9) {
                        setTypeHtml(imageStyle, book, text.substring(9, endInt))
                        continue
                    }
                }
            }
            if (keepBlankLine && content.isBlank()) {
                // 空行占位段落：只占一行的高度，不产生字符
                addBlankLine()
                continue
            }
            var text = content.replace(srcReplaceChar, srcReplacementChar)
            if (isTextImageStyle && !containsNativeReviewCard(text)) {
                val srcList = LinkedList<String>()
                val clickList = LinkedList<String?>()
                sb.setLength(0)
                val matcher = AppPattern.imgPattern.matcher(text)
                while (matcher.find()) {
                    matcher.group(1)?.let { src ->
                        val bubbleResult = tryParseForcedBubbleSrcWithClick(src)
                        srcList.add(bubbleResult.renderSrc)
                        clickList.add(bubbleResult.click)
                        matcher.appendReplacement(sb, srcReplaceStr)
                    }
                }
                matcher.appendTail(sb)
                text = sb.toString()
                wordCount += text.replace(noWordCountRegex, "").length
                setTypeText(
                    book,
                    text,
                    contentPaint,
                    contentPaintTextHeight,
                    contentPaintFontMetrics,
                    imageStyle,
                    srcList = srcList,
                    clickList = clickList,
                    bodyHighlightStyles = bodyHighlightStyles,
                    bodyHighlightStart = bodyHighlightStyles.startAt(contentIndex),
                )
            } else {
                if (breakPageAfterImage && isSetTypedImage) {
                    isSetTypedImage = false
                    prepareNextPageIfNeed()
                }
                var start = 0
                // 本段排版文本在全文中的起始偏移；被大图拆成多段时随 flush / 跳图推进
                var layoutTextOffset = bodyHighlightStyles.startAt(contentIndex)
                val srcList = LinkedList<String>()
                val clickList = LinkedList<String?>()
                sb.setLength(0)
                var isFirstLine = true
                if (content.contains("<img")) {
                    val matcher = AppPattern.imgPattern.matcher(text)
                    while (matcher.find()) {
                        currentCoroutineContext().ensureActive()
                        val img = resolveImage(matcher.group(1)!!, imageStyle)
                        if (start < matcher.start()) {
                            sb.append(text.subSequence(start, matcher.start()))
                        }
                        when (img.style) {
                            "TEXT" -> {
                                sb.append(reviewChar)
                                srcList.add(img.src)
                                clickList.add(img.click)
                            }
                            "text" -> {
                                sb.append(srcReplaceChar)
                                srcList.add(img.src)
                                clickList.add(img.click)
                            }
                            else -> {
                                val textBefore = sb.toString()
                                if (textBefore.isNotBlank()) {
                                    wordCount += textBefore.replace(noWordCountRegex, "").length
                                    setTypeText(
                                        book,
                                        textBefore,
                                        contentPaint,
                                        contentPaintTextHeight,
                                        contentPaintFontMetrics,
                                        "TEXT",
                                        isFirstLine = isFirstLine,
                                        srcList = srcList,
                                        clickList = clickList,
                                        bodyHighlightStyles = bodyHighlightStyles,
                                        bodyHighlightStart = layoutTextOffset,
                                    )
                                    layoutTextOffset += textBefore.length
                                    sb.setLength(0)
                                    isFirstLine = false
                                }
                                setResolvedImage(img)
                                // 大图不进排版文本，跳过全文中对应的占位字符
                                layoutTextOffset += 1
                                isSetTypedImage = !img.hidden
                            }
                        }
                        start = matcher.end()
                    }
                }
                if (start < content.length) {
                    if (breakPageAfterImage && isSetTypedImage) {
                        isSetTypedImage = false
                        prepareNextPageIfNeed()
                    }
                    sb.append(content.subSequence(start, content.length))
                }
                text = sb.toString()
                if (text.isNotBlank()) {
                    wordCount += text.replace(noWordCountRegex, "").length
                    setTypeText(
                        book,
                        text,
                        contentPaint,
                        contentPaintTextHeight,
                        contentPaintFontMetrics,
                        "TEXT",
                        isFirstLine = isFirstLine,
                        srcList = srcList,
                        clickList = clickList,
                        bodyHighlightStyles = bodyHighlightStyles,
                        bodyHighlightStart = layoutTextOffset,
                    )
                }
            }
            pendingTextPage.lines.lastOrNull()?.isParagraphEnd = true
            stringBuilder.finishParagraphText()
        }
        return wordCount
    }

    /**
     * 排版一个空行：占一行的高度，不产生任何字符列。
     *
     * 空行由 [io.legado.app.help.book.ContentProcessor] 在开启"保留空行"时以空段落的形式
     * 放进 textList，这里给它一个与正文行等高的空行，原文的空行在排版结果里就仍然留白。
     *
     * 空行不是段落，有三处约束：
     * - **不能**标记 [TextLine.isParagraphEnd]，也**不能**往 stringBuilder 追加 "\n"：
     *   page.text 里会多出一个换行，而朗读的 contentList 会把空文本条目过滤掉
     *   （BaseReadAloudService: `.split("\n").filter { it.isNotEmpty() }`），两个列表从此错位，
     *   听书高亮就会跟不上实际朗读的段落。
     * - **不能**保留 [calcTextLinePosition] 算出来的段落号（故随后归零）：空行恰好排在分页边界
     *   （它正好是某页最后一行、下一段从下一页开头排）时，该页会多出一个 0 字长的"幽灵段落"，
     *   `TextPage.paragraphs` 比正文多一条，按页听书的段落索引
     *   （[TextChapter.getParagraphNum] 的 pageSplit 分支）与实际朗读段落从此错一位。
     * - 段落号归零不会断号：下一段的首行按 `paragraphNum > 0` 找到的是上一段的末行，
     *   仍接在上一段之后编号。
     */
    private suspend fun addBlankLine() {
        prepareNextPageIfNeed(durY + contentPaintTextHeight)
        val textLine = TextLine()
        textLine.text = ""
        // 只借 calcTextLinePosition 算好行在章节/页面里的字符位置，段落号随后归零
        calcTextLinePosition(textPages, textLine, stringBuilder.length)
        textLine.paragraphNum = 0
        textLine.upLayoutTopBottom(durY, contentPaintTextHeight, contentPaintFontMetrics)
        val textPage = pendingTextPage
        textPage.addLine(textLine)
        durY += contentPaintTextHeight * lineSpacingExtra
        if (textPage.height < durY) {
            textPage.height = durY
        }
    }

    private fun containsNativeReviewCard(text: String): Boolean {
        val matcher = AppPattern.imgPattern.matcher(text)
        while (matcher.find()) {
            val src = matcher.group(1) ?: continue
            if (NativeReviewCardDisplayPolicy.resolve(
                    src, nativeReviewSettings.showTypes, nativeReviewSettings.convertLegacySvg,
                ) != NativeReviewCardDisplayPolicy.Mode.ORIGINAL
            ) return true
        }
        return false
    }

    /**
     * 按本次排版捕获的卡片字体与模板测量块级原生卡片，无法容纳或元数据无效时返回 null。
     * 保留原 src 供点击与预览使用；有 SVG 载体时缓存原图，纯原生来源则由图片提供器按需生成导出图。
     */
    private suspend fun resolveNativeReviewCard(rawSrc: String): ResolvedImage? {
        if (!NativeReviewCard.hasMetadata(rawSrc)) return null
        // 先完成有界解析，不能在超大或损坏 options 上调用普通图片的宽松解析。
        val card = NativeReviewCard.parse(rawSrc) ?: return null
        val matcher = paramPattern.matcher(rawSrc)
        if (!matcher.find()) return null
        val options = GSON.fromJsonObject<Map<String, String>>(rawSrc.substring(matcher.end()))
            .getOrNull() ?: return null
        // v1 只增强块级 SVG，不能把内联图片或普通插图改成卡片。
        if (!options["style"].equals("full", ignoreCase = true)) return null
        val template = nativeReviewSettings.template
        val paint = TextPaint(contentPaint).apply {
            textSize = android.util.TypedValue.applyDimension(
                android.util.TypedValue.COMPLEX_UNIT_SP,
                nativeReviewSettings.legacyTextSize.toFloat(),
                layoutContext.displayMetrics,
            )
        }
        val width = visibleWidth
        val height = visibleHeight.toInt().coerceAtLeast(1)
        val textColor = layoutContext.textColor
        val bgColor = layoutContext.bgColor
        val night = layoutContext.night
        // 先拒绝版面容不下的卡片，再按需联网加载头像；两次测量沿用同一主题与字体快照。
        val geometry = NativeReviewCardRenderer.prepare(
            rawSrc, width, height, paint, textColor, bgColor, template, isNightTheme = night,
            typography = nativeReviewSettings.typography,
            scaledDensity = layoutContext.displayMetrics.scaledDensity,
            density = layoutContext.displayMetrics.density,
        ) ?: return null
        val avatarUrls = if (template.avatarVisibleFor(card.kind)) {
            when (card) {
                is NativeReviewCard.AuthorSay -> listOf(card.avatarUrl)
                is NativeReviewCard.ChapterSay -> card.reviews.map { it.avatarUrl }
                is NativeReviewCard.Review -> emptyList()
            }
        } else emptyList()
        val avatarBitmaps = NativeReviewAvatarCache.loadAll(avatarUrls)
        val plan = if (avatarBitmaps.isEmpty()) geometry else NativeReviewCardRenderer.prepare(
            rawSrc, width, height, paint, textColor, bgColor, template, avatarBitmaps, night,
            typography = nativeReviewSettings.typography,
            scaledDensity = layoutContext.displayMetrics.scaledDensity,
            density = layoutContext.displayMetrics.density,
        ) ?: return null
        // 纯原生元数据没有 SVG 载体，导出时由 ImageProvider 延迟渲染；仅为有载体的来源缓存原图。
        if (!NativeReviewCard.isNativeSource(rawSrc)) {
            ImageProvider.cacheImage(book, rawSrc, layoutContext.bookSource)
        }
        val click = options["pclick"]?.takeIf { it.isNotBlank() }
            ?: options["click"]?.takeIf { it.isNotBlank() }
        return ResolvedImage(rawSrc, Book.imgStyleFull, plan.size, click, false, plan)
    }

    /** 无 SVG 载体不能缩成空白图片：超高卡片完整交给正文分页，且不解释正文中的 HTML。 */
    private suspend fun setResolvedImage(image: ResolvedImage) {
        if (image.hidden) return
        val fallback = image.fallbackText
        if (fallback == null) {
            setTypeImage(book, image.src, contentPaintTextHeight, image.style,
                image.size, image.click, image.isAnimated, image.nativeCard)
            return
        }
        for (paragraph in fallback.split('\n')) {
            currentCoroutineContext().ensureActive()
            if (paragraph.isEmpty()) {
                addBlankLine()
                continue
            }
            setTypeText(book, paragraph, contentPaint, contentPaintTextHeight,
                contentPaintFontMetrics, "TEXT", clickList = null)
            pendingTextPage.lines.lastOrNull()?.isParagraphEnd = true
            stringBuilder.finishParagraphText()
        }
    }

    private class ResolvedImage(
        val src: String,
        val style: String?,
        val size: Size,
        val click: String?,
        val isAnimated: Boolean,
        val nativeCard: NativeReviewCardRenderer.Prepared? = null,
        val fallbackText: String? = null,
        val hidden: Boolean = false,
    )

    /**
     * 解析标题与正文 <img> 的地址及 URL 选项，统一处理原生气泡、点击脚本和图片尺寸。
     */
    private suspend fun resolveImage(rawImgSrc: String, imageStyle: String?): ResolvedImage {
        val mode = NativeReviewCardDisplayPolicy.resolve(
            rawImgSrc, nativeReviewSettings.showTypes, nativeReviewSettings.convertLegacySvg,
        )
        if (mode == NativeReviewCardDisplayPolicy.Mode.HIDDEN) {
            return ResolvedImage(rawImgSrc, Book.imgStyleFull, Size(0, 0), null, false, hidden = true)
        }
        if (mode == NativeReviewCardDisplayPolicy.Mode.NATIVE) {
            resolveNativeReviewCard(rawImgSrc)?.let { return it }
        }
        if (NativeReviewCard.isNativeSource(rawImgSrc)) {
            return ResolvedImage(
                rawImgSrc, Book.imgStyleFull, Size(0, 0), null, false,
                fallbackText = NativeReviewCard.fallbackText(rawImgSrc) ?: "[原生评论数据损坏]",
            )
        }
        val bubbleResult = tryParseForcedBubbleSrcWithClick(rawImgSrc)
        val imgSrc = bubbleResult.renderSrc
        val isBubble = ParagraphBubbleRenderer.isBubbleSrc(imgSrc)
        var style: String? = if (isBubble) "TEXT" else null
        var click: String? = if (isBubble) bubbleResult.click else null
        var imgSize = ImageProvider.getImageSize(book, imgSrc, layoutContext.bookSource)
        // 气泡 URL 走软件渲染，跳过 isGif 检测避免无意义判断
        val isAnimated = if (isBubble) false else ImageProvider.isGif(book, imgSrc, layoutContext.bookSource)
        val urlMatcher = paramPattern.matcher(imgSrc)
        if (urlMatcher.find()) {
            var width: String? = null
            val urlOptionStr = imgSrc.substring(urlMatcher.end())
            GSON.fromJsonObject<Map<String, String>>(urlOptionStr).getOrNull()?.let { map ->
                click = readerImageClick(map) ?: click
                map.forEach { (key, value) ->
                    when (key) {
                        "style" -> style = value
                        "width" -> width = value
                    }
                }
            }
            width?.takeIf { imgSize.width > 0 }?.let { value ->
                if (value.endsWith("%")) {
                    value.dropLast(1).toIntOrNull()?.let { percentage ->
                        val imgWidth = visibleWidth * percentage / 100
                        imgSize = Size(imgWidth, imgSize.height * imgWidth / imgSize.width)
                    }
                } else {
                    value.toIntOrNull()?.let { width ->
                        imgSize = Size(width, imgSize.height * width / imgSize.width)
                    }
                }
            }
        }
        val finalStyle = style ?: if (imgSize.width < SMALL_IMAGE_THRESHOLD_PX &&
            imgSize.height < SMALL_IMAGE_THRESHOLD_PX
        ) {
            "text"
        } else {
            imageStyle
        }
        return ResolvedImage(imgSrc, finalStyle, imgSize, click, isAnimated)
    }

    private fun TextLine.upLayoutTopBottom(y: Float, textHeight: Float, metrics: Paint.FontMetrics) {
        lineTop = paddingTop + y
        lineBottom = lineTop + textHeight
        lineBase = lineBottom - metrics.descent
    }

    private fun onPageCompleted() {
        val textPage = pendingTextPage
        textPage.index = textPages.size
        textPage.chapterIndex = bookChapter.index
        textPage.chapterSize = chaptersSize
        textPage.title = displayTitle
        textPage.doublePage = doublePage
        textPage.paddingTop = paddingTop
        textPage.isCompleted = true
        textPage.textChapter = textChapter
        textPage.upLinesPosition(
            layoutContext.textBottomJustify, contentPaintTextHeight, lineSpacingExtra,
            visibleHeight, paddingTop + visibleHeight,
        )
        textPage.upRenderHeight()
        textPages.add(textPage)
        if (!textPage.isResumed) {
            channel.trySend(textPage)
        }
        try {
            listener?.onLayoutPageCompleted(textPages.lastIndex, textPage)
        } catch (e: Exception) {
            e.printStackTrace()
            AppLog.put("调用布局进度监听回调出错\n${e.localizedMessage}", e)
        }
    }

    private fun onCompleted() {
        channel.close()
        try {
            listener?.onLayoutCompleted()
        } catch (e: Exception) {
            e.printStackTrace()
            AppLog.put("调用布局进度监听回调出错\n${e.localizedMessage}", e)
        } finally {
            listener = null
        }
    }

    private fun onException(e: Throwable) {
        channel.close(e)
        if (e is CancellationException) {
            listener = null
            return
        }
        try {
            listener?.onLayoutException(e)
        } catch (e: Exception) {
            e.printStackTrace()
            AppLog.put("调用布局进度监听回调出错\n${e.localizedMessage}", e)
        } finally {
            listener = null
        }
    }

    /**
     * 获取拆分完的章节数据
     */
    private suspend fun getTextChapter(
        book: Book,
        bookChapter: BookChapter,
        displayTitle: String,
        bookContent: BookContent,
    ) {
        val contents = splitReaderVideoBlocks(preprocessBubbleJs(bookContent.textList), videoBaseUrl, adaptSpecialStyle)
        val imageStyle = layoutContext.imageStyle
        val isSingleImageStyle = imageStyle.equals(Book.imgStyleSingle, true)

        if (titleMode != 2 || bookChapter.isVolume || contents.isEmpty()) {
            var firstLine = true
            // 标题非隐藏
            // 分段只在这一处改动显示用的字符串，不写回 displayTitle：页眉页脚、书架、目录、
            // 朗读标题仍用未分段的标题，替换规则与正文首行去重的判断对象也不会被改动
            val showTitle = ChapterTitleSplitter.split(
                displayTitle,
                layoutContext.titleSplitMode,
                layoutContext.titleSplitValue,
            )
            // 只有本次分段真正切出了多行，标题各行之间才改用独立的标题行距（不跟随正文行距段距）。
            // 用 showTitle != displayTitle 判定而非单纯看行数：书源自带的换行标题在未开启
            // 分段（或分段未命中）时仍按正文行距排，不受这项新设置影响
            val titleLines = showTitle.splitNotBlank("\n")
            val useTitleLineSpacing = titleLines.size > 1 && showTitle != displayTitle
            titleLines.forEach { text ->
                val srcList = LinkedList<String>()
                val clickList = LinkedList<String?>()
                // firstLine 下面会被置 false，先把本行是不是首行记下来，供字号与封面图判断
                val isTitleFirstLine = firstLine
                val titleImg = if (firstLine) {
                    firstLine = false
                    bookChapter.imgUrl
                } else {
                    null
                }
                val imgText = if (titleImg.isNullOrEmpty()) {
                    null
                } else {
                    val img = resolveImage(titleImg, imageStyle)
                    when (img.style) {
                        "text" -> {
                            srcList.add(img.src)
                            clickList.add(img.click)
                            srcReplaceChar
                        }
                        "TEXT" -> {
                            srcList.add(img.src)
                            clickList.add(img.click)
                            reviewChar
                        }
                        else -> {
                            setResolvedImage(img)
                            null
                        }
                    }
                }
                setTypeText(
                    book,
                    if (imgText != null) text + imgText else text,
                    if (isTitleFirstLine) titlePaint else titleSubPaint,
                    if (isTitleFirstLine) titlePaintTextHeight else titleSubPaintTextHeight,
                    if (isTitleFirstLine) titlePaintFontMetrics else titleSubPaintFontMetrics,
                    imageStyle,
                    srcList = srcList,
                    clickList = clickList,
                    isTitle = true,
                    emptyContent = contents.isEmpty(),
                    isVolumeTitle = bookChapter.isVolume,
                    useTitleLineSpacing = useTitleLineSpacing,
                )
                pendingTextPage.lines.last().isParagraphEnd = true
                stringBuilder.append("\n")
            }
            durY += titleBottomSpacing

            // 如果是单图模式且当前页有内容，强制分页
            if (isSingleImageStyle && pendingTextPage.lines.isNotEmpty() && contents.isNotEmpty()) {
                prepareNextPageIfNeed()
            }
        }

        val isTextImageStyle = imageStyle.equals(Book.imgStyleText, true)
        val bodyHighlightStyles = buildBodyHighlightStyles(contents)

        val wordCount = layoutBodyContents(
            contents = contents,
            imageStyle = imageStyle,
            isTextImageStyle = isTextImageStyle,
            bodyHighlightStyles = bodyHighlightStyles,
            breakPageAfterImage = isSingleImageStyle,
        )
        val chapterWordCount = StringUtils.wordCountFormat(wordCount.toString())
        bookChapter.wordCount = chapterWordCount
        appDb.bookChapterDao.upWordCount(bookChapter.bookUrl, bookChapter.url, chapterWordCount)
        val textPage = pendingTextPage
        val endPadding = layoutContext.endPadding
        val durYPadding = durY + endPadding
        if (textPage.height < durYPadding) {
            textPage.height = durYPadding
        } else {
            textPage.height += endPadding
        }
        textPage.text = stringBuilder.toString()
        currentCoroutineContext().ensureActive()
        onPageCompleted()
        pendingTextPage = TextPage()
        stringBuilder.clear()
        durY = 0f
        absStartX = paddingLeft
        onCompleted()
    }

    private suspend fun setTypeVideo(video: ReaderVideo, terminal: Boolean) {
        video.poster?.let { poster ->
            try {
                ImageProvider.cacheImage(book, poster, layoutContext.bookSource)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 封面失败不阻断正文或视频播放，仍显示可点击的播放占位。
                AppLog.put("视频封面加载失败: ${e.localizedMessage}", e)
            }
        }
        val geometry = readerVideoGeometry(
            contentWidth = visibleWidth.toFloat(),
            contentHeight = visibleHeight.toFloat(),
            usedHeight = durY,
            paragraphSpacing = contentPaintTextHeight * paragraphSpacing / 10f,
            terminal = terminal,
            scrolling = pageAnim == PageAnim.scrollPageAnim,
        )
        if (geometry.breakBefore) prepareNextPageIfNeed()
        val height = geometry.height
        val line = TextLine(isImage = true).apply {
            text = " "
            lineTop = durY + paddingTop
            lineBottom = lineTop + height
            isLeftLine = !doublePage || absStartX < viewWidth / 2
        }
        calcTextLinePosition(textPages, line, stringBuilder.length)
        line.addColumn(VideoColumn(
            start = absStartX.toFloat(),
            end = absStartX + visibleWidth.toFloat(),
            video = video,
            baseUrl = videoBaseUrl.orEmpty(),
            key = "${book.bookUrl}#${bookChapter.index}#${line.chapterPosition}#${video.src}",
        ))
        stringBuilder.append(' ')
        pendingTextPage.addLine(line)
        durY += height + geometry.spacingAfter
    }

    /**
     * 排版图片
     */
    private suspend fun setTypeImage(
        book: Book,
        src: String,
        textHeight: Float,
        imageStyle: String?,
        size: Size,
        click: String?,
        isAnimated: Boolean = false,
        nativeCard: NativeReviewCardRenderer.Prepared? = null,
    ) {
        if (size.width > 0 && size.height > 0) {
            prepareNextPageIfNeed(durY)
            var height = size.height
            var width = size.width
            when (imageStyle?.uppercase()) {
                Book.imgStyleFull -> {
                    width = visibleWidth
                    height = size.height * visibleWidth / size.width
                    if (pageAnim != PageAnim.scrollPageAnim && height > visibleHeight - durY) {
                        if (height > visibleHeight) {
                            width = width * visibleHeight / height
                            height = visibleHeight
                        }
                        prepareNextPageIfNeed(durY + height)
                    }
                }

                Book.imgStyleSingle -> {
                    width = visibleWidth
                    height = size.height * visibleWidth / size.width
                    if (height > visibleHeight) {
                        width = width * visibleHeight / height
                        height = visibleHeight
                    }
                    if (durY > 0f) {
                        prepareNextPageIfNeed()
                    }

                    // 图片竖直方向居中：调整 Y 坐标
                    if (height < visibleHeight) {
                        val adjustHeight = (visibleHeight - height) / 2f
                        durY = adjustHeight // 将 Y 坐标设置为居中位置
                    }
                }

                else -> {
                    if (size.width > visibleWidth) {
                        height = size.height * visibleWidth / size.width
                        width = visibleWidth
                    }
                    if (height > visibleHeight) {
                        width = width * visibleHeight / height
                        height = visibleHeight
                    }
                    prepareNextPageIfNeed(durY + height)
                }
            }
            val textLine = TextLine(isImage = true)
            textLine.text = " "
            textLine.lineTop = durY + paddingTop
            durY += height
            textLine.lineBottom = durY + paddingTop
            val (start, end) = if (visibleWidth > width) {
                when (imageStyle?.uppercase()) {
                    "RIGHT" -> Pair(visibleWidth - width, visibleWidth)
                    "LEFT" -> Pair(0f, width)
                    else -> {
                        val adjustWidth = (visibleWidth - width) / 2f
                        Pair(adjustWidth, adjustWidth + width)
                    }
                }
            } else {
                Pair(0f, width)
            }
            textLine.addColumn(
                ImageColumn(
                    start = absStartX + start.toFloat(),
                    end = absStartX + end.toFloat(),
                    src = src,
                    click = click,
                    isAnimated = isAnimated,
                    nativeCard = nativeCard,
                ),
            )
            calcTextLinePosition(textPages, textLine, stringBuilder.length)
            stringBuilder.append(" ") // 确保翻页时索引计算正确
            pendingTextPage.addLine(textLine)
        }
        durY += textHeight * paragraphSpacing / 10f
    }

    /**
     * 排版html样式
     */
    private suspend fun setTypeHtml(
        imageStyle: String?,
        book: Book,
        htmlContent: String,
    ) {
        val textViewTagHandler = TextViewTagHandler()
        val protectedCards = NativeReviewCardHtml.protect(htmlContent)
        val spanned = applyHighlightRules(
            SpannableStringBuilder(
                protectedCards.html.parseAsHtml(
                    HtmlCompat.FROM_HTML_MODE_COMPACT,
                    tagHandler = textViewTagHandler,
                ),
            ),
        )
        val width = visibleWidth
        val textPaint = contentPaint
        // 九宫格"强制"策略：HTML 走 StaticLayout，只有把推开的宽度挂到邻字身上（Span），
        // 断行与两端对齐才会一起生效
        val neighborPush = computeNeighborPush(
            spanned,
            collectForcedBleedSegments(spanned),
            textPaint,
        ) { index -> textPaint.measureText(spanned, index, index + 1) }
        columnTrimEnd = neighborPush?.trimEnd
        columnIndentExtra = neighborPush?.indentAdd ?: 0f
        neighborPush?.let { push ->
            for (i in push.widthAdd.indices) {
                if (push.widthAdd[i] > 0f) {
                    spanned.setSpan(
                        HighlightSpacingSpan(push.widthAdd[i]),
                        i,
                        i + 1,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
            }
        }
        // 命中字距：同样挂到字符自身的推进宽度上，StaticLayout 断行与两端对齐才按真实宽度算；
        // 留白量另存一份，建列时从列范围里剥掉（背景不跟着变宽）
        applyMatchLetterSpacing(spanned)
        val textColor = layoutContext.textColor
        if (textPaint.color != textColor) {
            textPaint.color = textColor
        }
        val staticLayout = if (atLeastApi28) {
            StaticLayout.Builder.obtain(spanned, 0, spanned.length, textPaint, width)
                .setIncludePad(true)
                .setUseLineSpacingFromFallbacks(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            StaticLayout(
                spanned,
                textPaint,
                width,
                Layout.Alignment.ALIGN_NORMAL,
                1f,
                0f,
                true,
            )
        }
        val tempPaint = TextPaint(textPaint)
        for (lineIndex in 0 until staticLayout.lineCount) {
            val lineStart = staticLayout.getLineStart(lineIndex)
            val lineEnd = staticLayout.getLineEnd(lineIndex)
            if (lineStart == lineEnd) { // 这一行没有内容，跳过
                continue
            }
            // 保护后的卡片独占一行，在建立文字行之前排版；跳过 ImageSpan 占位行，
            // 避免同一行正文与块图重叠或在 stringBuilder 中产生双重位置。
            val cardSource = spanned.getSpans(lineStart, lineEnd, ImageSpan::class.java)
                .firstNotNullOfOrNull { span -> protectedCards.sources[span.source] }
            if (cardSource != null) {
                val image = resolveImage(cardSource, imageStyle)
                setResolvedImage(image)
                continue
            }
            val textLine = TextLine(isHtml = true)
            val lineText = StringBuilder()
            val lineLeft = staticLayout.getLineLeft(lineIndex)
            textLine.startX = absStartX + lineLeft // x坐标
            val mLineTop = staticLayout.getLineTop(lineIndex).toFloat()
            val mLineBottom = staticLayout.getLineBottom(lineIndex).toFloat()
            val lineHeight = mLineBottom - mLineTop
            prepareNextPageIfNeed(durY + lineHeight)
            textLine.upLayoutTopBottom(durY, lineHeight, textPaint.fontMetrics) // y坐标

            val columns = mutableListOf<BaseColumn>()
            var charIndex = lineStart
            while (charIndex < lineEnd) {
                val char = spanned[charIndex].toString()
                lineText.append(char)
                if (char == "\n") {
                    textLine.isParagraphEnd = true
                    durY += lineHeight * paragraphSpacing / 10f // 段距
                    charIndex++
                    continue
                }
                val charX = staticLayout.getPrimaryHorizontal(charIndex)
                // 命中字距已算进布局推进宽度，列范围要把它剥掉，背景才不会被留白撑宽
                val spacingBeforeChar = matchSpacingBefore?.getOrNull(charIndex) ?: 0f
                val spacingAfterChar = matchSpacingAfter?.getOrNull(charIndex) ?: 0f
                val textSize = extractTextSize(spanned, charIndex, textPaint.textSize)
                val textColor = extractTextColor(spanned, charIndex)
                val linkUrl = extractLinkUrl(spanned, charIndex)
                val highlightStyle = extractHighlightStyle(spanned, charIndex)
                val underlineMode = highlightStyle?.underlineMode ?: 0
                val underlineColor = highlightStyle?.underlineColor
                val bgColor = highlightStyle?.bgColor
                val bgImage = highlightStyle?.bgImage ?: ""
                val bgImageFit = highlightStyle?.bgImageFit ?: 0
                val bgImageScale = highlightStyle?.bgImageScale ?: 1f
                val npLeft = highlightStyle?.npLeft ?: 0.1f
                val npTop = highlightStyle?.npTop ?: 0.1f
                val npRight = highlightStyle?.npRight ?: 0.1f
                val npBottom = highlightStyle?.npBottom ?: 0.1f
                val bgBleedMode = highlightStyle?.bgBleedMode ?: HighlightRule.BLEED_SMART
                val bgSpacingLeft = highlightStyle?.bgSpacingLeft ?: 0f
                val bgSpacingRight = highlightStyle?.bgSpacingRight ?: 0f
                val bgSpacingTop = highlightStyle?.bgSpacingTop ?: 0f
                val bgSpacingBottom = highlightStyle?.bgSpacingBottom ?: 0f
                val highlightFontPath = extractFontPath(spanned, charIndex)
                val charRight = if (charIndex + 1 < lineEnd) {
                    staticLayout.getPrimaryHorizontal(charIndex + 1)
                } else {
                    tempPaint.textSize = textSize
                    // 行尾字符无下一列可取坐标，需按该字符实际字体测宽，保持与绘制一致；
                    // 该字符自带命中字距时，布局推进宽度里已含留白，量宽时一并补上口径才一致
                    tempPaint.typeface = HighlightFontCache.getTypefaceFor(
                        highlightFontPath,
                        textPaint.typeface,
                    ) ?: textPaint.typeface
                    val charWidth = tempPaint.measureText(char)
                    charX + charWidth + spacingBeforeChar + spacingAfterChar
                }
                var needAddText = true
                spanned.getSpans(charIndex, charIndex + 1, ImageSpan::class.java).firstOrNull()?.let image@ { span ->
                    // 处理图片
                    val source = span.source ?: return@image
                    val urlMatcher = paramPattern.matcher(source)
                    if (urlMatcher.find()) {
                        val urlOptionStr = source.substring(urlMatcher.end())
                        val urlOption = GSON.fromJsonObject<Map<String, String>>(urlOptionStr).getOrNull() ?: return@image
                        var iStyle = urlOption["style"]
                        val width = urlOption["width"]
                        // 强制软件气泡检测（提前到 getImageSize 之前，避免对气泡 URL 执行无意义的网络请求）
                        val bubbleResult = tryParseForcedBubbleSrcWithClick(source)
                        val forcedBubbleSrc = bubbleResult.renderSrc
                        val isForcedBubble = ParagraphBubbleRenderer.isBubbleSrc(forcedBubbleSrc) &&
                            !ParagraphBubbleRenderer.isBubbleSrc(source)
                        val click = if (isForcedBubble) {
                            bubbleResult.click
                        } else {
                            listOfNotNull(urlOption["pclick"]?.takeIf { it.isNotBlank() }, urlOption["click"]?.takeIf { it.isNotBlank() }).firstOrNull()
                        }
                        val effectiveSrc = if (isForcedBubble) forcedBubbleSrc else source
                        var imgSize = ImageProvider.getImageSize(book, effectiveSrc, layoutContext.bookSource)
                        val isAnimated = if (isForcedBubble) false else ImageProvider.isGif(book, source, layoutContext.bookSource)
                        width?.takeIf { imgSize.width > 0 }?.let { value ->
                            if (value.endsWith("%")) {
                                value.dropLast(1).toIntOrNull()?.let { percentage ->
                                    val imgWidth = visibleWidth * percentage / 100
                                    imgSize = Size(imgWidth, imgSize.height * imgWidth / imgSize.width)
                                }
                            } else {
                                value.toIntOrNull()?.let { width ->
                                    imgSize = Size(width, imgSize.height * width / imgSize.width)
                                }
                            }
                        }
                        if (isForcedBubble) {
                            iStyle = "TEXT"
                        } else if (iStyle == null) {
                            iStyle = if (imgSize.width < 80 && imgSize.height < 80) {
                                "text"
                            } else {
                                imageStyle
                            }
                        }
                        when (iStyle?.uppercase()) {
                            "TEXT" -> {
                                val renderSrc = if (isForcedBubble) forcedBubbleSrc else source
                                if (!ParagraphBubbleRenderer.isBubbleSrc(renderSrc)) {
                                    ImageProvider.cacheImage(book, renderSrc, layoutContext.bookSource)
                                }
                                columns.add(
                                    ImageColumn(
                                        start = absStartX + charX,
                                        end = absStartX + charRight,
                                        src = renderSrc,
                                        click = click,
                                        isAnimated = if (ParagraphBubbleRenderer.isBubbleSrc(renderSrc)) false else isAnimated,
                                    ),
                                )
                            }
                            else -> {
                                setTypeImage(
                                    book,
                                    source,
                                    contentPaintTextHeight,
                                    iStyle,
                                    imgSize,
                                    click,
                                    isAnimated,
                                )
                            }
                        }
                    } else {
                        val bubbleResult = tryParseForcedBubbleSrcWithClick(source)
                        val forcedSrc = bubbleResult.renderSrc
                        val isBubble = ParagraphBubbleRenderer.isBubbleSrc(forcedSrc)
                        if (isBubble) {
                            columns.add(
                                ImageColumn(
                                    start = absStartX + charX,
                                    end = absStartX + charRight,
                                    src = forcedSrc,
                                    click = bubbleResult.click,
                                    isAnimated = false,
                                ),
                            )
                        } else {
                            val imgSize = ImageProvider.getImageSize(book, source, layoutContext.bookSource)
                            val isAnimated = ImageProvider.isGif(book, source, layoutContext.bookSource)
                            setTypeImage(
                                book,
                                source,
                                contentPaintTextHeight,
                                imageStyle,
                                imgSize,
                                null,
                                isAnimated,
                            )
                        }
                    }
                    needAddText = false
                }
                // 只认自定义标签用的 ReplacementSpan：邻字外推挂的 HighlightSpacingSpan
                // 与命中字距挂的 BoundarySpacingSpan 都不算
                spanned.getSpans(charIndex, charIndex + 1, ReplacementSpan::class.java)
                    .firstOrNull { it !is HighlightSpacingSpan && it !is BoundarySpacingSpan }?.let { _ ->
                        // 自定义标签
                        if (char == HR_PLACE_CHAR) {
                            columns.add(
                                TextHtmlColumn(
                                    absStartX.toFloat(),
                                    (absStartX + width - paddingRight).toFloat(),
                                    HR_PLACE_STR,
                                    textSize,
                                    textColor,
                                    linkUrl,
                                    underlineMode,
                                    underlineColor,
                                    bgColor = bgColor,
                                    bgImage = bgImage,
                                    bgImageFit = bgImageFit,
                                    bgImageScale = bgImageScale,
                                    npLeft = npLeft,
                                    npTop = npTop,
                                    npRight = npRight,
                                    npBottom = npBottom,
                                    bgBleedMode = bgBleedMode,
                                    bgSpacingLeft = bgSpacingLeft,
                                    bgSpacingRight = bgSpacingRight,
                                    bgSpacingTop = bgSpacingTop,
                                    bgSpacingBottom = bgSpacingBottom,
                                    fontPath = highlightFontPath,
                                ),
                            )
                            needAddText = false
                        }
                    }
                if (needAddText) {
                    columns.add(
                        TextHtmlColumn(
                            absStartX + charX + spacingBeforeChar,
                            // 九宫格"强制"外推与命中字距给字符多加的宽度都要扣掉，否则背景会跟着一起变宽
                            absStartX + charRight -
                                (columnTrimEnd?.getOrNull(charIndex) ?: 0f) - spacingAfterChar,
                            char,
                            textSize,
                            textColor,
                            linkUrl,
                            underlineMode,
                            underlineColor,
                            bgColor = bgColor,
                            bgImage = bgImage,
                            bgImageFit = bgImageFit,
                            bgImageScale = bgImageScale,
                            npLeft = npLeft,
                            npTop = npTop,
                            npRight = npRight,
                            npBottom = npBottom,
                            bgBleedMode = bgBleedMode,
                            bgSpacingLeft = bgSpacingLeft,
                            bgSpacingRight = bgSpacingRight,
                            bgSpacingTop = bgSpacingTop,
                            bgSpacingBottom = bgSpacingBottom,
                            fontPath = highlightFontPath,
                        ),
                    )
                }
                charIndex++
                if (charIndex == lineEnd && lineIndex == staticLayout.lineCount - 1) {
                    textLine.isParagraphEnd = true
                    durY += lineHeight * paragraphSpacing / 10f // 段距
                }
            }
            textLine.text = lineText.toString()
            if (textFullJustify && !textLine.isParagraphEnd) {
                justifyHtmlLine(columns, textLine, visibleWidth)
            } else {
                textLine.addColumns(columns)
            }
            calcTextLinePosition(textPages, textLine, stringBuilder.length)
            stringBuilder.append(lineText)
            val textPage = pendingTextPage
            textPage.addLine(textLine)
            durY += lineHeight * lineSpacingExtra // 行距
            if (textPage.height < durY) {
                textPage.height = durY
            }
        }
    }

    /**
     * 对HTML行进行两端对齐
     */
    private fun justifyHtmlLine(
        columns: MutableList<BaseColumn>,
        textLine: TextLine,
        lineWidth: Int,
    ) {
        if (columns.isEmpty()) return
        // 计算当前行的总宽度
        val firstCol = columns.first()
        val lastCol = columns.last()
        val currentWidth = lastCol.end - firstCol.start
        // 计算剩余空间
        val residualWidth = lineWidth - currentWidth

        if (residualWidth <= 0) {
            textLine.addColumns(columns)
            return
        }

        // 统计空格数量
        val spaceCount = columns.count {
            (it as? TextBaseColumn)?.charData == " "
        }

        if (spaceCount > 1) {
            // 多个空格：调整空格间距
            val spaceIncrement = residualWidth / spaceCount
            textLine.wordSpacing = spaceIncrement

            // 重新计算字符位置
            var currentX = firstCol.start
            for (i in columns.indices) {
                val col = columns[i]
                val width = col.end - col.start

                if ((col as? TextBaseColumn)?.charData == " " && i != columns.lastIndex) {
                    // 空格，增加额外的间距
                    col.start = currentX
                    col.end = currentX + width + spaceIncrement
                    currentX = col.end
                } else {
                    // 非空格或最后一个字符
                    col.start = currentX
                    col.end = currentX + width
                    currentX = col.end
                }

                textLine.addColumn(col)
            }
        } else {
            // 没有或只有一个空格：调整字符间距
            val gapCount = columns.lastIndex
            if (gapCount > 0) {
                val charIncrement = residualWidth / gapCount
                var currentX = firstCol.start
                for (i in columns.indices) {
                    val col = columns[i]
                    val width = col.end - col.start

                    if (i != columns.lastIndex) {
                        // 非最后一个字符，增加额外的间距
                        col.start = currentX
                        col.end = currentX + width + charIncrement
                        currentX = col.end
                    } else {
                        // 最后一个字符，不增加额外间距
                        col.start = currentX
                        col.end = currentX + width
                    }

                    textLine.addColumn(col)
                }
            } else {
                // 只有一个字符，不需要调整
                textLine.addColumns(columns)
            }
        }
    }

    private fun extractTextSize(spanned: Spanned, index: Int, defaultSize: Float): Float {
        val relativeSpans = spanned.getSpans(index, index + 1, RelativeSizeSpan::class.java)
        // 如果有 RelativeSizeSpan，基于基准大小计算
        relativeSpans.firstOrNull()?.let { span ->
            return defaultSize * span.sizeChange
        }
//        val sizeSpans = spanned.getSpans(index, index + 1, AbsoluteSizeSpan::class.java)
//        sizeSpans.firstOrNull()?.let { span ->
//            return span.size.toFloat()
//        }
        return defaultSize
    }

    private fun extractTextColor(spanned: Spanned, index: Int): Int? {
        val foregroundSpans = spanned.getSpans(index, index + 1, ForegroundColorSpan::class.java)
        return foregroundSpans.lastOrNull()?.foregroundColor
    }

    private fun extractFontPath(spanned: Spanned, index: Int): String {
        val spans = spanned.getSpans(index, index + 1, HighlightTypefaceSpan::class.java)
        return spans.lastOrNull()?.fontPath.orEmpty()
    }

    /**
     * 高亮规则指定字体时，按高亮字体重新测量对应字符宽度，
     * 保证排版宽度与最终绘制一致。
     */
    private fun adjustWidthsForHighlightFont(
        text: String,
        widthsArray: FloatArray,
        charStyles: Array<CharStyle?>?,
        textPaint: TextPaint,
    ) {
        if (charStyles == null) return
        for (i in text.indices) {
            val fontPath = charStyles[i]?.font
            if (fontPath.isNullOrEmpty()) continue
            // 原 width 为 0 的下标属于代理对/组合字符簇的延续，重测会破坏聚类
            if (widthsArray[i] <= 0f) continue
            val typeface = HighlightFontCache.getTypefaceFor(fontPath, textPaint.typeface) ?: continue
            highlightFontPaint.textSize = textPaint.textSize
            highlightFontPaint.letterSpacing = textPaint.letterSpacing
            highlightFontPaint.textScaleX = textPaint.textScaleX
            highlightFontPaint.textSkewX = textPaint.textSkewX
            highlightFontPaint.typeface = typeface
            widthsArray[i] = highlightFontPaint.measureText(text, i, i + 1)
        }
    }

    /**
     * 存在高亮字体时，把命中区间包成带 HighlightTypefaceSpan 的 SpannableString，
     * 让 StaticLayout 断行测量与逐字符列宽使用同一套字体，避免行宽错位。
     */
    private fun buildFontAwareLayoutText(
        text: String,
        charStyles: Array<CharStyle?>?,
        widthAdd: FloatArray? = null,
    ): CharSequence {
        if (charStyles == null) return text
        var spanStart = -1
        var spanFont = ""
        var spannable: SpannableString? = null
        for (i in 0..text.length) {
            val font = if (i < text.length) charStyles[i]?.font.orEmpty() else ""
            if (font != spanFont) {
                if (spanFont.isNotEmpty() && spanStart in 0 until i) {
                    val sb = spannable ?: SpannableString(text).also { spannable = it }
                    sb.setSpan(
                        HighlightTypefaceSpan(spanFont),
                        spanStart,
                        i,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
                spanStart = i
                spanFont = font
            }
        }
        // 邻字外推：把多占的宽度挂到邻字身上，StaticLayout 断行与两端对齐才会按真实宽度计算
        if (widthAdd != null) {
            for (i in widthAdd.indices) {
                if (widthAdd[i] > 0f) {
                    val sb = spannable ?: SpannableString(text).also { spannable = it }
                    sb.setSpan(
                        HighlightSpacingSpan(widthAdd[i]),
                        i,
                        i + 1,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
            }
        }
        return spannable ?: text
    }

    private fun extractHighlightStyle(spanned: CharSequence, index: Int): HighlightStyleSpan? {
        val spans = (spanned as? Spanned)?.getSpans(
            index,
            index + 1,
            HighlightStyleSpan::class.java,
        ) ?: return null
        if (spans.isEmpty()) return null
        var underlineMode = 0
        var underlineColor = 0xFF63C37D.toInt()
        var underlineWidth = 1f
        var underlineOffset = 2f
        var underlineSvgPath = ""
        var bgColor: Int? = null
        var bgImage = ""
        var bgImageFit = 0
        var bgImageScale = 1f
        var npLeft = 0.1f
        var npTop = 0.1f
        var npRight = 0.1f
        var npBottom = 0.1f
        var bgBleedMode = HighlightRule.BLEED_SMART
        var bgSpacingLeft = 0f
        var bgSpacingRight = 0f
        var bgSpacingTop = 0f
        var bgSpacingBottom = 0f
        var hasUnderline = false
        var hasBgImage = false
        var hasBgColor = false
        spans.forEach { span ->
            if (span.underlineMode != 0) {
                underlineMode = span.underlineMode
                underlineColor = span.underlineColor
                underlineWidth = span.underlineWidth
                underlineOffset = span.underlineOffset
                underlineSvgPath = span.underlineSvgPath
                hasUnderline = true
            }
            if (span.bgImage.isNotEmpty()) {
                bgImage = span.bgImage
                bgImageFit = span.bgImageFit
                bgImageScale = span.bgImageScale
                npLeft = span.npLeft
                npTop = span.npTop
                npRight = span.npRight
                npBottom = span.npBottom
                bgBleedMode = span.bgBleedMode
                bgSpacingLeft = span.bgSpacingLeft
                bgSpacingRight = span.bgSpacingRight
                bgSpacingTop = span.bgSpacingTop
                bgSpacingBottom = span.bgSpacingBottom
                hasBgImage = true
            }
            if (span.bgColor != null) {
                bgColor = span.bgColor
                hasBgColor = true
            }
        }
        if (!hasUnderline && !hasBgImage && !hasBgColor) return null
        return HighlightStyleSpan(
            underlineMode = if (hasUnderline) underlineMode else 0,
            underlineColor = underlineColor,
            underlineWidth = underlineWidth,
            underlineOffset = underlineOffset,
            underlineSvgPath = if (hasUnderline) underlineSvgPath else "",
            bgColor = if (hasBgColor) bgColor else null,
            bgImage = if (hasBgImage) bgImage else "",
            bgImageFit = if (hasBgImage) bgImageFit else 0,
            bgImageScale = if (hasBgImage) bgImageScale else 1f,
            npLeft = if (hasBgImage) npLeft else 0.1f,
            npTop = if (hasBgImage) npTop else 0.1f,
            npRight = if (hasBgImage) npRight else 0.1f,
            npBottom = if (hasBgImage) npBottom else 0.1f,
            bgBleedMode = bgBleedMode,
            bgSpacingLeft = bgSpacingLeft,
            bgSpacingRight = bgSpacingRight,
            bgSpacingTop = bgSpacingTop,
            bgSpacingBottom = bgSpacingBottom,
        )
    }

    private fun extractLinkUrl(spanned: Spanned, index: Int): String? {
        // 检查URLSpan（超链接）
        val urlSpans = spanned.getSpans(index, index + 1, URLSpan::class.java)
        urlSpans.firstOrNull()?.let { span ->
            return span.url
        }
        return null
    }

    /**
     * 对整章正文做一次高亮匹配，构建每字符样式数组。
     *
     * 与逐段建 SpannableStringBuilder 再 setSpan 的旧方案等价，
     * 但每条规则只产生一个共享样式对象，命中只做数组写入，
     * 排版期逐字符消费改为数组下标访问。
     *
     * 拼接时与排版侧保持一致：先把 img 标签压成单个占位字符再拼，
     * 保证 starts 里的偏移与排版文本逐字符对齐——否则含段评气泡/插图的段落
     * 会把它后面的段落整体推偏，跨段规则的高亮会落到气泡或错误字符上。
     *
     * 占位必须是单字符：排版侧气泡用 reviewChar、小图用 srcReplaceStr（取值为单字符），
     * 大图不进排版文本而由游标 +1；若把占位改成多字符，偏移会静默错位且不报错。
     */
    private fun buildBodyHighlightStyles(contents: List<String>): BodyHighlightStyles {
        // 无正文高亮规则时不必拼全文跑正则（styles 为 null，排版期不设置任何样式）
        if (compiledHighlightRules.none { it.rule.appliesTo(false, book.name, book.origin) }) {
            return BodyHighlightStyles(null, emptyList())
        }
        val starts = ArrayList<Int>(contents.size)
        val fullText = StringBuilder()
        val imgSb = StringBuffer()
        contents.forEachIndexed { index, content ->
            starts.add(fullText.length)
            val text = if (ReaderVideoParser.parse(content) != null) {
                " "
            } else {
                content.replace(srcReplaceChar, srcReplacementChar)
            }
            imgSb.setLength(0)
            val matcher = AppPattern.imgPattern.matcher(text)
            while (matcher.find()) {
                // 与排版侧一致：img 标签压缩为单个占位字符（气泡/小图在排版文本里就是单字符，
                // 大图由排版游标跳过），维持偏移对齐
                matcher.appendReplacement(imgSb, reviewChar.toString())
            }
            matcher.appendTail(imgSb)
            fullText.append(imgSb)
            if (index != contents.lastIndex) {
                fullText.append('\n')
            }
        }
        if (fullText.isEmpty()) {
            return BodyHighlightStyles(null, starts)
        }
        return BodyHighlightStyles(
            createHighlightStyles(fullText.toString(), isTitle = false),
            starts,
        )
    }

    /**
     * 对指定文本按启用的高亮规则生成每字符样式数组，无命中时返回 null。
     * 重叠规则按字段级合并，与旧 Span 方案的合并语义一致。
     */
    private fun createHighlightStyles(text: String, isTitle: Boolean): Array<CharStyle?>? {
        if (text.isEmpty()) return null
        var styles: Array<CharStyle?>? = null
        compiledHighlightRules.forEach { compiled ->
            if (!compiled.rule.appliesTo(isTitle, book.name, book.origin)) return@forEach
            compiled.regex.findAll(text).forEach { match ->
                val start = match.range.first
                val end = match.range.last + 1
                if (start >= end) return@forEach
                val style = compiled.charStyle
                val active = styles ?: arrayOfNulls<CharStyle>(text.length).also { styles = it }
                for (i in start until end) {
                    // 命中字距只落在命中段首尾字符上：留白属于命中段与邻字之间，段内不加
                    val charStyle = style.withMatchBoundary(i == start, i == end - 1)
                    active[i] = when (val existing = active[i]) {
                        null -> charStyle
                        else -> existing.mergedWith(charStyle)
                    }
                }
            }
        }
        return styles
    }

    private fun applyHighlightRules(
        spannable: SpannableStringBuilder,
        isTitle: Boolean = false,
    ): SpannableStringBuilder {
        compiledHighlightRules.forEach { compiled ->
            // 按标题/正文作用域和书籍作用域过滤
            if (!compiled.rule.appliesTo(isTitle, book.name, book.origin)) return@forEach
            applyRuleSpans(spannable, compiled.rule, compiled.regex)
        }
        return spannable
    }

    private fun applyRuleSpans(
        spannable: SpannableStringBuilder,
        rule: HighlightRule,
        regex: Regex,
    ) {
        regex.findAll(spannable).forEach { match ->
            val start = match.range.first
            val end = match.range.last + 1
            if (start >= end) return@forEach
            applyRuleSpan(spannable, rule, start, end)
        }
    }

    private fun applyRuleSpan(
        spannable: SpannableStringBuilder,
        rule: HighlightRule,
        start: Int,
        end: Int,
    ) {
        val style = HighlightRuleStyle.from(rule)
        style.textColor?.let { color ->
            spannable.setSpan(
                ForegroundColorSpan(color),
                start,
                end,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
        if (style.font.isNotBlank()) {
            // 字体属于影响测量的样式，StaticLayout 排版需要 MetricAffectingSpan
            spannable.setSpan(
                HighlightTypefaceSpan(style.font),
                start,
                end,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
        // 只设了命中字距的规则同样要带样式 Span：留白靠它传给排版测量
        if (style.hasDecoration || style.hasLetterSpacing) {
            spannable.setSpan(
                HighlightStyleSpan(style),
                start,
                end,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun setTypeText(
        book: Book,
        text: String,
        textPaint: TextPaint,
        textHeight: Float,
        fontMetrics: Paint.FontMetrics,
        imageStyle: String?,
        isTitle: Boolean = false,
        isFirstLine: Boolean = true,
        emptyContent: Boolean = false,
        isVolumeTitle: Boolean = false,
        /**
         * 是否是「分段后的标题」行：只有正文标题被分段成多行时才为 true。
         * 这些行之间用独立的标题行距，不跟随正文行距与段距（未分段时标题只有一行，
         * 行距段距本就不生效，行为与原先完全一致）。
         */
        useTitleLineSpacing: Boolean = false,
        srcList: LinkedList<String>? = null,
        clickList: LinkedList<String?>?,
        bodyHighlightStyles: BodyHighlightStyles? = null,
        bodyHighlightStart: Int? = null,
    ) {
        // 整章样式数组按段落切片；无整章上下文时（标题、被图片分割的残段）就地扫描
        val charStyles = if (!isTitle && bodyHighlightStyles != null && bodyHighlightStart != null) {
            bodyHighlightStyles.stylesAt(bodyHighlightStart, text.length)
        } else {
            createHighlightStyles(text, isTitle)
        }
        val widthsArray = allocateFloatArray(text.length)
        textPaint.getTextWidthsCompat(text, widthsArray, reviewCharWidth)
        adjustWidthsForHighlightFont(text, widthsArray, charStyles, textPaint)
        // 调整气泡内联宽度
        if (srcList != null && srcList.isNotEmpty()) {
            var imageIndex = 0
            text.forEachIndexed { index, char ->
                if (char == srcReplaceChar || char == reviewChar) {
                    val src = srcList.getOrNull(imageIndex)
                    if (src != null && ParagraphBubbleRenderer.isBubbleSrc(src)) {
                        widthsArray[index] = ParagraphBubbleRenderer.inlineWidth(textPaint.textSize)
                    }
                    imageIndex++
                }
            }
        }
        // 九宫格"强制"策略：把左右邻字向外推开一个正文字距。加宽写进 widthsArray 参与断行与两端
        // 对齐，列末尾再按 trimEnd 扣回来，保证背景本身不被撑宽（见 computeNeighborPush）
        // 标题左对齐（且没有被"居中"分支接管）时行首就是正文列左边界，行首匹配要靠整行右移让出背景
        val titleStartAligned = isTitle &&
            !isMiddleTitle &&
            !isRightTitle &&
            !emptyContent &&
            !isVolumeTitle &&
            imageStyle?.uppercase() != Book.imgStyleSingle
        // 标题右对齐时行末（最后一行/单行）就是正文列右边界，行末匹配要靠整行左移让出背景
        val titleEndAligned = isTitle &&
            isRightTitle &&
            !emptyContent &&
            !isVolumeTitle &&
            imageStyle?.uppercase() != Book.imgStyleSingle
        // 正文段首无缩进时行首同样是正文列左边界，行首匹配也要整行右移让出背景（段首带缩进时走
        // computeNeighborPush 的缩进右移路径；被图片分割出的续段首行没有缩进、同样适用）；
        // 正文段末匹配落在末行，末行是左对齐的、没有可整体左移的余量，改为按需压缩行宽
        val indentLength = paragraphIndentLength(text, isTitle)
        val bodyStartAligned = !isTitle && indentLength == 0
        val neighborPush = computeNeighborPush(
            text,
            collectForcedBleedSegments(charStyles),
            textPaint,
            indentLength,
            titleStartAligned || bodyStartAligned,
            titleEndAligned || !isTitle,
        ) { index -> widthsArray.getOrElse(index) { 0f } }
        columnTrimEnd = neighborPush?.trimEnd
        columnIndentExtra = neighborPush?.indentAdd ?: 0f
        // 逐列排版在加字符时直接按字符样式让出命中字距，不需要 HTML 路径那份坐标修正
        matchSpacingBefore = null
        matchSpacingAfter = null
        neighborPush?.let { push ->
            for (i in push.widthAdd.indices) {
                if (push.widthAdd[i] != 0f) widthsArray[i] += push.widthAdd[i]
            }
        }
        // 命中字距要计入断行，否则行尾命中时整行会被压窄、与预览的换行位置不一致；
        // 但列位置在加字符时按留白让位（见 addCharsToLine*），所以留白只并进"断行用的副本"，
        // 不污染 widthsArray，避免同一份留白被算两次
        // 注意 widthsArray 是复用缓存，长度可能大于 text.length（见 allocateFloatArray，
        // 上一段更长时尾部留下的还是脏数据），这里只能按文本长度取值
        val matchSpacingWidths = charStyles.matchSpacingWidths(text.length)
        val layoutWidthsArray = if (matchSpacingWidths == null) {
            widthsArray
        } else {
            FloatArray(text.length) { index ->
                widthsArray.getOrElse(index) { 0f } + matchSpacingWidths[index]
            }
        }
        // 标点允许行首是「无视中文标点禁则」的诉求，只有自研断行器能实现（StaticLayout 由平台
        // 按 UAX#14 硬编码避头尾，无 API 可关），因此该开关开启时强制走 ZhLayout
        val layout = if (useZhLayout || allowPunctAtLineStart) {
            val (words, widths) = measureTextSplit(text, layoutWidthsArray)
            val indentSize = if (isFirstLine) paragraphIndent.length else 0
            ZhLayout(
                text,
                textPaint,
                visibleWidth,
                words,
                widths,
                indentSize,
                ignorePunctRules = allowPunctAtLineStart,
            )
        } else {
            StaticLayout(
                buildFontAwareLayoutText(
                    text,
                    charStyles,
                    mergeWidthAdd(neighborPush?.widthAdd, matchSpacingWidths),
                ),
                textPaint,
                visibleWidth,
                Layout.Alignment.ALIGN_NORMAL,
                0f,
                0f,
                true,
            )
        }
        durY = when {
            // 标题y轴居中
            emptyContent && textPages.isEmpty() -> {
                val textPage = pendingTextPage
                if (textPage.lineSize == 0) {
                    val ty = (visibleHeight - layout.lineCount * textHeight) / 2
                    if (ty > titleTopSpacing) ty else titleTopSpacing.toFloat()
                } else {
                    var textLayoutHeight = layout.lineCount * textHeight
                    val fistLine = textPage.getLine(0)
                    if (fistLine.lineTop < textLayoutHeight + titleTopSpacing) {
                        textLayoutHeight = fistLine.lineTop - titleTopSpacing
                    }
                    textPage.lines.forEach {
                        it.lineTop -= textLayoutHeight
                        it.lineBase -= textLayoutHeight
                        it.lineBottom -= textLayoutHeight
                    }
                    durY - textLayoutHeight
                }
            }

            isTitle && textPages.isEmpty() && pendingTextPage.lines.isEmpty() -> {
                when (imageStyle?.uppercase()) {
                    Book.imgStyleSingle -> {
                        val ty = (visibleHeight - layout.lineCount * textHeight) / 2
                        if (ty > titleTopSpacing) ty else titleTopSpacing.toFloat()
                    }

                    else -> durY + titleTopSpacing
                }
            }

            else -> durY
        }
        for (lineIndex in 0 until layout.lineCount) {
            val textLine = TextLine(isTitle = isTitle)
            // 测量用的画笔就是本行绘制用的画笔：标题分段次行在这里落下缩放后的字号，
            // 否则绘制层按 isTitle 回退到首行标题画笔，次行字号调了不生效
            textLine.lineTextPaint = textPaint
            val lineStart = layout.getLineStart(lineIndex)
            val lineEnd = layout.getLineEnd(lineIndex)
            val lineText = text.substring(lineStart, lineEnd)
            // 命中行行距：包含命中的行才加，同一行内上/下留白各取较大值
            val (highlightLineTop, highlightLineBottom) =
                extractLineSpacing(charStyles, lineStart, lineEnd)
            // 命中行行距也要算进翻页判断，否则命中行落在页底时会被推到版面外看不见
            prepareNextPageIfNeed(durY + highlightLineTop + textHeight + highlightLineBottom)
            // 本行命中字距实际占的宽度：两端对齐与标题对齐的基准都要含它，否则整行右侧溢出
            val lineMatchSpacing = charStyles.measureLineMatchSpacing(lineStart, lineEnd)
            val (words, widths) = measureTextSplit(lineText, widthsArray, lineStart)
            val desiredWidth = widths.fastSum()
            textLine.text = lineText
            // 行首匹配让出的外扩量加在整行起始偏移上（标题首行；正文无缩进的段首同理，
            // 只有首行会被行首匹配影响）
            val lineStartExtra = if (lineIndex == 0) {
                neighborPush?.lineStartAdd ?: 0f
            } else {
                0f
            }
            // 标题右对齐时段末匹配让出的外扩量从整行起始偏移里扣掉（只有最后一行/单行会被段末匹配影响）
            val titleEndExtra = if (isTitle && lineIndex == layout.lineCount - 1) {
                neighborPush?.lineEndSub ?: 0f
            } else {
                0f
            }
            // 正文段末匹配的外扩量：末行右端空白不够时按两端对齐的方式压缩行宽让出（标题右对齐
            // 用"整行左移"，正文末行左对齐、没有可左移的余量）；空白足够则无需处理
            val endBleed = if (!isTitle && lineIndex == layout.lineCount - 1) {
                neighborPush?.lineEndSub ?: 0f
            } else {
                0f
            }
            // 行尾要压回 visibleWidth - endBleed 才放得下背景右缘；末行右侧空白不足时才需要压缩
            // （行宽判断同样要含命中字距，留白是真实占位）
            val endSqueezeNeeded = endBleed > 0f &&
                (visibleWidth - lineStartExtra - desiredWidth - lineMatchSpacing) < endBleed
            // 行末落在九宫格气泡段里（匹配延续到下一行）：行末没有邻字可推（computeNeighborPush 的
            // widthAdd 会落到下一行首字上，对本行无效）、也没有段末压缩可借。参考 MD3 分支：排版期
            // 把角装饰宽度让出来——两端对齐按负 residual 压缩行宽、自然排列由 exceed 压回——
            // 行末照常画出角，不再溢出正文列右边界被裁掉。预留量与绘制层外扩口径一致：
            // min(角厚, 一个字宽) + 手动右间距（nineSliceSideWidth 已按字号夹一次）；
            // 严格策略不外扩、不预留；段末行走上面的 endBleed 分支、标题走 titleEndExtra，都不重复算
            val wrapEndBleed = if (!isTitle && lineIndex < layout.lineCount - 1 && lineEnd > lineStart) {
                val endStyle = charStyles?.getOrNull(lineEnd - 1)
                if (endStyle?.bgImage?.isNotEmpty() == true &&
                    endStyle.bgBleedMode != HighlightRule.BLEED_STRICT
                ) {
                    TextLine.getBgBitmap(endStyle.bgImage)?.let { bitmap ->
                        TextLine.nineSliceSideWidth(
                            bitmap,
                            endStyle.npLeft,
                            endStyle.npRight,
                            textPaint.textSize,
                        )[1] + (endStyle.bgSpacingRight * textPaint.textSize).coerceAtLeast(0f)
                    } ?: 0f
                } else {
                    0f
                }
            } else {
                0f
            }
            // 行首落在九宫格气泡段里（续行行首）：行首没有邻字可推（computeNeighborPush 的
            // widthAdd 落在上一行末字上，对本行无效），强制策略的左角会溢出正文列左边界被裁掉。
            // 参考 MD3 分支：把行内容整体右移左角宽——两端对齐把右移量同步补进 desiredWidth
            // （行尾仍落在正文列右边界，行内容被压缩让位）、自然排列超出时由 exceed 压回。
            // 预留量 = min(左角厚, 一个字宽) + 手动左间距，与绘制层强制外扩口径一致；
            // 智能策略行首只外扩 0.1em 最小兜底量（不随预留变大）、严格策略不外扩，都不需要预留；
            // 段首行（lineStart == 0）的行首匹配由 lineStartAdd / indentAdd 机制负责，不在这里重复算
            val wrapStartBleed = if (!isTitle && lineStart > 0) {
                val startStyle = charStyles?.getOrNull(lineStart)
                if (startStyle?.bgImage?.isNotEmpty() == true &&
                    startStyle.bgBleedMode == HighlightRule.BLEED_FORCE
                ) {
                    TextLine.getBgBitmap(startStyle.bgImage)?.let { bitmap ->
                        TextLine.nineSliceSideWidth(
                            bitmap,
                            startStyle.npLeft,
                            startStyle.npRight,
                            textPaint.textSize,
                        )[0] + (startStyle.bgSpacingLeft * textPaint.textSize).coerceAtLeast(0f)
                    } ?: 0f
                } else {
                    0f
                }
            } else {
                0f
            }
            when (lineIndex) {
                0 if layout.lineCount > 1 && !isTitle && isFirstLine -> {
                    // 多行的第一行 非标题
                    addCharsToLineFirst(
                        book, absStartX, textLine, words, textPaint,
                        desiredWidth, lineMatchSpacing, widths, srcList, clickList, charStyles, lineStart,
                        lineStartExtra,
                        wrapEndBleed,
                    )
                }
                layout.lineCount - 1 -> {
                    // 最后一行、单行
                    // 标题x轴对齐
                    val startX = if (isTitle) {
                        when {
                            isMiddleTitle ||
                                emptyContent ||
                                isVolumeTitle ||
                                imageStyle?.uppercase() == Book.imgStyleSingle -> {
                                (visibleWidth - desiredWidth - lineMatchSpacing) / 2
                            }
                            // 右对齐：扣掉段末匹配让出的外扩量，背景右侧边缘正好落在正文列右边界；
                            // 行满时扣成负数会把左侧文字挤进页边距，改为保住文字、外扩量部分溢出
                            isRightTitle -> (visibleWidth - desiredWidth - lineMatchSpacing - titleEndExtra)
                                .coerceAtLeast(0f)
                            else -> lineStartExtra
                        }
                    } else {
                        // 单行正文段落同样可能吃到行首匹配的整行右移；
                        // 行首落在气泡段内时整体右移 wrapStartBleed 让出左角（下方两个分支共用）
                        (if (lineIndex == 0) lineStartExtra else 0f) + wrapStartBleed
                    }
                    if (!isTitle && textFullJustify && endSqueezeNeeded) {
                        // 末行右端放不下段末外扩：走两端对齐的压缩分布。addCharsToLineMiddle 的
                        // 行尾基准是 visibleWidth，desiredWidth 补上全部外扩量后 residual 恒为负、
                        // 行尾正好落在 visibleWidth - endBleed，背景右缘贴住正文列右边界。
                        // 这里的负 residual 是刻意压缩，clampNegativeResidual 必须关掉
                        addCharsToLineMiddle(
                            book, absStartX, textLine, words, textPaint,
                            desiredWidth + startX + endBleed + lineMatchSpacing, startX,
                            widths, srcList, clickList, charStyles, lineStart,
                            clampNegativeResidual = false,
                        )
                    } else {
                        addCharsToLineNatural(
                            book, absStartX, textLine, words,
                            startX, !isTitle && lineIndex == 0, widths, srcList, clickList, charStyles, lineStart,
                        )
                    }
                }
                else -> {
                    if (isTitle) {
                        // 标题对齐
                        val startX = when {
                            isMiddleTitle ||
                                emptyContent ||
                                isVolumeTitle ||
                                imageStyle?.uppercase() == Book.imgStyleSingle -> {
                                (visibleWidth - desiredWidth - lineMatchSpacing) / 2
                            }
                            isRightTitle -> visibleWidth - desiredWidth - lineMatchSpacing
                            else -> lineStartExtra
                        }
                        addCharsToLineNatural(
                            book, absStartX, textLine, words,
                            startX, false, widths, srcList, clickList, charStyles, lineStart,
                        )
                    } else {
                        // 中间行；续段（被图片分割出的残段）首行没有缩进、同样可能吃到行首匹配的
                        // 整行右移，desiredWidth 同步补上右移量、命中字距一并补上，
                        // 让行尾仍落在正文列右边界（留白已参与自然换行，不允许再压负 residual）；
                        // 行首/行末落在气泡段内时再补各自的预留量（行首右移让出左角、行末压缩让出
                        // 右角），都是刻意的负 residual（行首/行末没有邻字可推）
                        addCharsToLineMiddle(
                            book, absStartX, textLine, words, textPaint,
                            desiredWidth + lineStartExtra + wrapStartBleed + lineMatchSpacing,
                            lineStartExtra + wrapStartBleed,
                            widths, srcList, clickList, charStyles, lineStart,
                            clampNegativeResidual = lineMatchSpacing > 0f &&
                                wrapEndBleed <= 0f && wrapStartBleed <= 0f,
                            wrapEndBleed = wrapEndBleed,
                        )
                    }
                }
            }
            if (doublePage) {
                textLine.isLeftLine = absStartX < viewWidth / 2
            }
            calcTextLinePosition(textPages, textLine, stringBuilder.length)
            stringBuilder.append(lineText)
            // 上留白把整行下移，下留白加在行后：命中行与上下行之间留出空白，行盒本身高度不变
            textLine.upLayoutTopBottom(durY + highlightLineTop, textHeight, fontMetrics)
            textLine.useTitleLineSpacing = useTitleLineSpacing
            val textPage = pendingTextPage
            textPage.addLine(textLine)
            // 分段后的标题行之间用独立的标题行距；其余行（正文、未分段的单行标题）跟随正文行距
            val lineSpacing = if (useTitleLineSpacing) titleLineSpacing else lineSpacingExtra
            durY += highlightLineTop + textHeight * lineSpacing + highlightLineBottom
            if (textPage.height < durY) {
                textPage.height = durY
            }
        }
        // 分段后的标题行之间不加正文段距；其余段落照旧
        if (!useTitleLineSpacing) {
            durY += textHeight * paragraphSpacing / 10f
        }
    }

    /** 合并两份"额外宽度"数组（九宫格外推 + 命中字距），都为 null 时返回 null */
    private fun mergeWidthAdd(a: FloatArray?, b: FloatArray?): FloatArray? = when {
        a == null -> b
        b == null -> a
        else -> FloatArray(a.size) { a[it] + b.getOrElse(it) { 0f } }
    }

    /**
     * 命中行上下行距：取 [start, end) 范围内命中字符给出的上/下留白（px），无命中行为 (0, 0)。
     */
    private fun extractLineSpacing(
        charStyles: Array<CharStyle?>?,
        start: Int,
        end: Int,
    ): Pair<Float, Float> {
        if (charStyles == null || end <= start) return 0f to 0f
        var top = 0f
        var bottom = 0f
        for (index in start.coerceAtLeast(0) until minOf(end, charStyles.size)) {
            val style = charStyles[index] ?: continue
            if (!style.lineSpacingEnabled) continue
            if (style.lineSpacingTop > top) top = style.lineSpacingTop
            if (style.lineSpacingBottom > bottom) bottom = style.lineSpacingBottom
        }
        return top to bottom
    }

    private fun calcTextLinePosition(
        textPages: ArrayList<TextPage>,
        textLine: TextLine,
        sbLength: Int,
    ) {
        val lastLine = pendingTextPage.lines.lastOrNull { it.paragraphNum > 0 }
            ?: textPages.lastOrNull()?.lines?.lastOrNull { it.paragraphNum > 0 }
        val paragraphNum = when {
            lastLine == null -> 1
            lastLine.isParagraphEnd -> lastLine.paragraphNum + 1
            else -> lastLine.paragraphNum
        }
        textLine.paragraphNum = paragraphNum
        textLine.chapterPosition =
            (
                textPages.lastOrNull()?.lines?.lastOrNull()?.run {
                    chapterPosition + charSize + if (isParagraphEnd) 1 else 0
                } ?: 0
                ) + sbLength
        textLine.pagePosition = sbLength
    }

    /**
     * 有缩进,两端对齐
     */
    private suspend fun addCharsToLineFirst(
        book: Book,
        absStartX: Int,
        textLine: TextLine,
        words: List<String>,
        textPaint: TextPaint,
        /**自然排版长度**/
        desiredWidth: Float,
        /** 本行命中字距占的宽度：两端对齐的剩余宽度要扣掉它 **/
        lineMatchSpacing: Float,
        textWidths: List<Float>,
        srcList: LinkedList<String>?,
        clickList: LinkedList<String?>?,
        charStyles: Array<CharStyle?>?,
        lineStart: Int,
        /** 行首匹配让出的外扩量：整行右移让出背景（与标题左对齐同理，正文仅无缩进的段首会出现） **/
        startExtra: Float = 0f,
        /** 行末落在气泡段内时预留的角装饰宽度（见调用方 wrapEndBleed） **/
        wrapEndBleed: Float = 0f,
    ) {
        var x = startExtra
        if (!textFullJustify) {
            addCharsToLineNatural(
                book, absStartX, textLine, words,
                x, true, textWidths, srcList, clickList, charStyles, lineStart,
                extraRightMargin = wrapEndBleed,
            )
            return
        }
        val bodyIndent = paragraphIndent
        val indentExtra = columnIndentExtra
        repeat(bodyIndent.length) { index ->
            // 段首有"强制"外扩时，最后一个缩进列要多让出外扩量，缩进后的文字随之整体右移
            val x1 = x + indentCharWidth +
                if (index == bodyIndent.lastIndex) indentExtra else 0f
            textLine.addColumn(
                TextColumn(
                    charData = ChapterProvider.indentChar,
                    start = absStartX + x,
                    end = absStartX + x1,
                ),
            )
            x = x1
            textLine.indentWidth = x
        }
        textLine.indentSize = bodyIndent.length
        if (words.size > bodyIndent.length) {
            val text1 = words.subList(bodyIndent.length, words.size)
            val textWidths1 = textWidths.subList(bodyIndent.length, textWidths.size)
            addCharsToLineMiddle(
                book, absStartX, textLine, text1, textPaint,
                // 整行右移让出背景后，两端对齐的终点要扣回同样的量，行尾仍落在正文列右边界
                // （有缩进时 startExtra 恒为 0，缩进路径不受影响）
                desiredWidth + startExtra + lineMatchSpacing, x, textWidths1, srcList, clickList,
                charStyles, lineStart + bodyIndent.length,
                clampNegativeResidual = lineMatchSpacing > 0f && wrapEndBleed <= 0f,
                wrapEndBleed = wrapEndBleed,
            )
        }
    }

    /**
     * 无缩进,两端对齐
     */
    private suspend fun addCharsToLineMiddle(
        book: Book,
        absStartX: Int,
        textLine: TextLine,
        words: List<String>,
        textPaint: TextPaint,
        /**
         * 自然排版长度：字形宽度之和，再加上行首让位量与本行命中字距（调用方已补）。
         * 命中字距必须算进来，否则两端对齐后整行会多出留白那么宽，高亮文字从右侧溢出
         */
        desiredWidth: Float,
        /**起始x坐标**/
        startX: Float,
        textWidths: List<Float>,
        srcList: LinkedList<String>?,
        clickList: LinkedList<String?>?,
        charStyles: Array<CharStyle?>?,
        lineStart: Int,
        /**
         * 是否禁止 residual 为负（只有带命中字距的行才传 true）。
         *
         * 命中字距已经参与自然换行，再按负 residual 分配等于把正文字符压到一起（字挤在一起）；
         * 而**刻意压缩整行**给段末外扩让位的分支仍然是负 residual（见 setTypeText 的
         * endSqueezeNeeded 分支），所以默认保持旧行为、由调用方决定。
         */
        clampNegativeResidual: Boolean = false,
        /** 行末落在气泡段内时预留的角装饰宽度：两端对齐按负 residual 压缩行宽让出，
         *  自然排列由 exceed 压回（见调用方 wrapEndBleed 的注释） */
        wrapEndBleed: Float = 0f,
    ) {
        if (!textFullJustify) {
            addCharsToLineNatural(
                book, absStartX, textLine, words,
                startX, false, textWidths, srcList,
                clickList, charStyles, lineStart,
                extraRightMargin = wrapEndBleed,
            )
            return
        }
        // 行末预留量让 residual 额外变负：两端对齐把行压缩 wrapEndBleed 宽，行尾正好落在
        // 正文列右边界 - wrapEndBleed，气泡右缘（文字 + 外扩）完整落在列内不被裁掉
        val residualWidth = (visibleWidth - desiredWidth - wrapEndBleed).let {
            if (clampNegativeResidual && wrapEndBleed <= 0f) it.coerceAtLeast(0f) else it
        }
        val spaceSize = words.count { it == " " }
        textLine.startX = absStartX + startX
        if (spaceSize > 1) {
            val d = residualWidth / spaceSize
            textLine.wordSpacing = d
            var x = startX
            for (index in words.indices) {
                val char = words[index]
                val cw = textWidths[index]
                // 命中字距：留白加在命中段与邻字之间（命中段跨行时行首/行尾同样让出），
                // 不计入字符列本身，背景也就不会跟着变宽
                val charIndex = lineStart + index
                x += charStyles.lineSpacingBefore(charIndex, index == 0)
                val x1 = if (char == " ") {
                    if (index != words.lastIndex) (x + cw + d) else (x + cw)
                } else {
                    (x + cw)
                }
                addCharToLine(
                    book, absStartX, textLine, char,
                    x, x1, index + 1 == words.size, srcList,
                    clickList, charStyles, charIndex,
                )
                x = x1 + charStyles.lineSpacingAfter(charIndex, index == words.lastIndex)
            }
        } else {
            val gapCount: Int = words.lastIndex
            val d = if (gapCount > 0) residualWidth / gapCount else 0f
            textLine.extraLetterSpacingOffsetX = -d / 2
            textLine.extraLetterSpacing = d / textPaint.textSize
            var x = startX
            for (index in words.indices) {
                val char = words[index]
                val cw = textWidths[index]
                // 命中字距：留白加在命中段与邻字之间（命中段跨行时行首/行尾同样让出），
                // 不计入字符列本身，背景也就不会跟着变宽
                val charIndex = lineStart + index
                x += charStyles.lineSpacingBefore(charIndex, index == 0)
                val x1 = if (index != words.lastIndex) (x + cw + d) else (x + cw)
                addCharToLine(
                    book, absStartX, textLine, char,
                    x, x1, index + 1 == words.size, srcList,
                    clickList, charStyles, charIndex,
                )
                x = x1 + charStyles.lineSpacingAfter(charIndex, index == words.lastIndex)
            }
        }
        exceed(absStartX, textLine, words)
    }

    /**
     * 自然排列
     */
    private suspend fun addCharsToLineNatural(
        book: Book,
        absStartX: Int,
        textLine: TextLine,
        words: List<String>,
        startX: Float,
        hasIndent: Boolean,
        textWidths: List<Float>,
        srcList: LinkedList<String>?,
        clickList: LinkedList<String?>?,
        charStyles: Array<CharStyle?>?,
        lineStart: Int,
        /** 行末落在气泡段内时预留的角装饰宽度（见调用方 wrapEndBleed） */
        extraRightMargin: Float = 0f,
    ) {
        val indentLength = paragraphIndent.length
        var x = startX
        textLine.startX = absStartX + startX
        for (index in words.indices) {
            val char = words[index]
            val cw = textWidths[index]
            // 命中字距：留白加在命中段与邻字之间（命中段跨行时行首/行尾同样让出），
            // 不计入字符列本身，背景也就不会跟着变宽
            val charIndex = lineStart + index
            x += charStyles.lineSpacingBefore(charIndex, index == 0)
            val x1 = x + cw
            addCharToLine(
                book,
                absStartX,
                textLine,
                char,
                x,
                x1,
                index + 1 == words.size,
                srcList,
                clickList,
                charStyles,
                charIndex,
            )
            x = x1 + charStyles.lineSpacingAfter(charIndex, index == words.lastIndex)
            if (hasIndent && index == indentLength - 1) {
                textLine.indentWidth = x
            }
        }
        exceed(absStartX, textLine, words, extraRightMargin)
    }

    /**
     * 添加字符
     */
    private suspend fun addCharToLine(
        book: Book,
        absStartX: Int,
        textLine: TextLine,
        char: String,
        xStart: Float,
        xEnd: Float,
        isLineEnd: Boolean,
        srcList: LinkedList<String>?,
        clickList: LinkedList<String?>?,
        charStyles: Array<CharStyle?>?,
        textIndex: Int,
    ) {
        val style = charStyles?.getOrNull(textIndex)
        val textColor = style?.textColor
        val underlineMode = style?.underlineMode ?: 0
        val underlineColor = style?.underlineColor
        val underlineWidth = style?.underlineWidth ?: 1f
        val underlineOffset = style?.underlineOffset ?: 2f
        val underlineSvgPath = style?.underlineSvgPath ?: ""
        val bgColor = style?.bgColor
        val bgImage = style?.bgImage ?: ""
        val bgImageFit = style?.bgImageFit ?: 0
        val bgImageScale = style?.bgImageScale ?: 1f
        val npLeft = style?.npLeft ?: 0.1f
        val npTop = style?.npTop ?: 0.1f
        val npRight = style?.npRight ?: 0.1f
        val npBottom = style?.npBottom ?: 0.1f
        val bgBleedMode = style?.bgBleedMode ?: HighlightRule.BLEED_SMART
        val bgSpacingLeft = style?.bgSpacingLeft ?: 0f
        val bgSpacingRight = style?.bgSpacingRight ?: 0f
        val bgSpacingTop = style?.bgSpacingTop ?: 0f
        val bgSpacingBottom = style?.bgSpacingBottom ?: 0f
        val fontPath = style?.font.orEmpty()
        val column = when {
            !srcList.isNullOrEmpty() && (char == srcReplaceStr || char == reviewStr) -> {
                val src = srcList.removeFirst()
                val click = clickList?.removeFirst()
                val isBubble = ParagraphBubbleRenderer.isBubbleSrc(src)
                if (!isBubble) {
                    ImageProvider.cacheImage(book, src, layoutContext.bookSource)
                }
                val isAnimated = if (isBubble) false else ImageProvider.isGif(book, src, layoutContext.bookSource)
                ImageColumn(
                    start = absStartX + xStart,
                    end = absStartX + xEnd,
                    src = src,
                    click = click,
                    isAnimated = isAnimated,
                )
            }
//            isLineEnd && char == ChapterProvider.reviewChar -> {
//                ReviewColumn(
//                    start = absStartX + xStart,
//                    end = absStartX + xEnd,
//                    count = 10
//                )
//            }

            else -> {
                TextColumn(
                    start = absStartX + xStart,
                    // 九宫格"强制"策略给最后一个字加的宽度要扣掉，否则背景会跟着一起变宽
                    end = absStartX + xEnd - (columnTrimEnd?.getOrNull(textIndex) ?: 0f),
                    charData = char,
                    textColor = textColor,
                    underlineMode = underlineMode,
                    underlineColor = underlineColor,
                    underlineWidth = underlineWidth,
                    underlineOffset = underlineOffset,
                    underlineSvgPath = underlineSvgPath,
                    bgColor = bgColor,
                    bgImage = bgImage,
                    bgImageFit = bgImageFit,
                    bgImageScale = bgImageScale,
                    npLeft = npLeft,
                    npTop = npTop,
                    npRight = npRight,
                    npBottom = npBottom,
                    bgBleedMode = bgBleedMode,
                    bgSpacingLeft = bgSpacingLeft,
                    bgSpacingRight = bgSpacingRight,
                    bgSpacingTop = bgSpacingTop,
                    bgSpacingBottom = bgSpacingBottom,
                    fontPath = fontPath,
                )
            }
        }
        textLine.addColumn(column)
    }

    /**
     * 超出边界处理
     */
    private fun exceed(
        absStartX: Int,
        textLine: TextLine,
        words: List<String>,
        /** 行末落在气泡段内时预留的角装饰宽度：行尾连同它一起压回正文列右边界内（参考 MD3 分支） */
        extraRightMargin: Float = 0f,
    ) {
        var size = words.size
        if (size < 2) return
        val visibleEnd = absStartX + visibleWidth
        val columns = textLine.columns
        var offset = 0
        val endColumn = if (words.last() == " ") {
            size--
            offset++
            columns[columns.lastIndex - 1]
        } else {
            columns.last()
        }
        val endX = endColumn.end.roundToInt() + extraRightMargin.roundToInt()
        if (endX > visibleEnd) {
            textLine.exceed = true
            val cc = (endX - visibleEnd) / size
            for (i in 0..<size) {
                textLine.getColumnReverseAt(i, offset).let {
                    val py = cc * (size - i)
                    it.start -= py
                    it.end -= py
                }
            }
        }
    }

    private suspend fun prepareNextPageIfNeed(requestHeight: Float = -1f) {
        if (requestHeight > visibleHeight || requestHeight == -1f) {
            val textPage = pendingTextPage
            // 双页的 durY 不正确，可能会小于实际高度
            if (textPage.height < durY) {
                textPage.height = durY
            }
            if (doublePage && absStartX < viewWidth / 2) {
                // 当前页面左列结束
                textPage.leftLineSize = textPage.lineSize
                absStartX = viewWidth / 2 + paddingLeft
            } else {
                // 当前页面结束,设置各种值
                if (textPage.leftLineSize == 0) {
                    textPage.leftLineSize = textPage.lineSize
                }
                textPage.text = stringBuilder.toString()
                currentCoroutineContext().ensureActive()
                onPageCompleted()
                // 新建页面
                pendingTextPage = TextPage()
                stringBuilder.clear()
                absStartX = paddingLeft
            }
            durY = 0f
        }
    }

    private fun allocateFloatArray(size: Int): FloatArray {
        if (size > floatArray.size) {
            floatArray = FloatArray(size)
        }
        return floatArray
    }

    /**
     * "邻字外推"的结果。
     *
     * [widthAdd] 参与断行与两端对齐：加在**邻字自己**的推进量上，所以剩下的文字仍然整齐；
     * [trimEnd] 记录加在"匹配区最后一个字"上的那份，建列时要从列末尾扣掉——否则背景会跟着
     * 一起变宽，等于没把邻字推开。
     */
    private class NeighborPush(val widthAdd: FloatArray, val trimEnd: FloatArray) {

        /**
         * 段首缩进额外让出的宽度：加在**最后一个缩进字**上，缩进后的文字整体右移。
         * 两端对齐的缩进列是按固定宽度重建的，读不到 [widthAdd]，所以额外带一份。
         */
        var indentAdd: Float = 0f

        /**
         * 行首额外右移量：匹配从**本行第一列**开始（行首没有邻字可推）时，把外扩量加到
         * 整行的起始偏移上，背景的左侧边缘就落在文字起始位置（见 [computeNeighborPush]）。
         */
        var lineStartAdd: Float = 0f

        /**
         * 行末额外左移量：匹配到**本行最后一列**（行末没有邻字可推）时，把外扩量从整行的
         * 起始偏移里扣掉，背景的右侧边缘就落在文字结束位置（见 [computeNeighborPush]）。
         */
        var lineEndSub: Float = 0f
    }

    /** 参与"邻字外推"计算的一段九宫格强制高亮（只保留与背景图外扩相关的字段） */
    private class BleedSegment(
        val start: Int,
        val end: Int,
        val bgImage: String,
        val spacingLeft: Float,
        val spacingRight: Float,
        val npLeft: Float,
        val npRight: Float,
    )

    private fun CharStyle.isForcedBleed(): Boolean = bgImage.isNotEmpty() &&
        bgImageFit == bgImageFitNine &&
        bgBleedMode == HighlightRule.BLEED_FORCE

    private fun CharStyle?.sameBleedAs(other: CharStyle): Boolean = this != null &&
        bgImage == other.bgImage &&
        bgImageFit == other.bgImageFit &&
        bgBleedMode == other.bgBleedMode &&
        npLeft == other.npLeft &&
        npRight == other.npRight &&
        bgSpacingLeft == other.bgSpacingLeft &&
        bgSpacingRight == other.bgSpacingRight

    private fun HighlightStyleSpan.isForcedBleed(): Boolean = bgImage.isNotEmpty() &&
        bgImageFit == bgImageFitNine &&
        bgBleedMode == HighlightRule.BLEED_FORCE

    /** 从整章字符样式数组里收集需要"推开邻字"的九宫格强制段 */
    private fun collectForcedBleedSegments(charStyles: Array<CharStyle?>?): List<BleedSegment> {
        if (charStyles == null) return emptyList()
        val segments = ArrayList<BleedSegment>()
        var index = 0
        while (index < charStyles.size) {
            val style = charStyles[index]
            if (style == null || !style.isForcedBleed()) {
                index++
                continue
            }
            var end = index + 1
            while (end < charStyles.size && charStyles[end].sameBleedAs(style)) end++
            segments.add(
                BleedSegment(
                    index,
                    end,
                    style.bgImage,
                    style.bgSpacingLeft,
                    style.bgSpacingRight,
                    style.npLeft,
                    style.npRight,
                ),
            )
            index = end
        }
        return segments
    }

    /** 从 HTML 的高亮 Span 里收集需要"推开邻字"的九宫格强制段 */
    private fun collectForcedBleedSegments(spanned: Spanned): List<BleedSegment> {
        val segments = ArrayList<BleedSegment>()
        spanned.getSpans(0, spanned.length, HighlightStyleSpan::class.java).forEach { span ->
            if (!span.isForcedBleed()) return@forEach
            val start = spanned.getSpanStart(span)
            val end = spanned.getSpanEnd(span)
            if (start < end) {
                segments.add(
                    BleedSegment(
                        start,
                        end,
                        span.bgImage,
                        span.bgSpacingLeft,
                        span.bgSpacingRight,
                        span.npLeft,
                        span.npRight,
                    ),
                )
            }
        }
        return segments
    }

    /**
     * 把命中字距挂到 HTML 段落的字符上，并记下每字符的留白量。
     *
     * 命中段首字符带左侧留白、尾字符带右侧留白（描边拆开是为了让留白落在命中段外侧，
     * 而不是挤进命中段内部）；重叠规则同一侧取较大值。
     */
    private fun applyMatchLetterSpacing(spanned: Spannable) {
        matchSpacingBefore = null
        matchSpacingAfter = null
        val spans = spanned.getSpans(0, spanned.length, HighlightStyleSpan::class.java)
            .filter { it.letterSpacingBefore > 0f || it.letterSpacingAfter > 0f }
        if (spans.isEmpty()) return
        val before = FloatArray(spanned.length)
        val after = FloatArray(spanned.length)
        spans.forEach { span ->
            val start = spanned.getSpanStart(span)
            val end = spanned.getSpanEnd(span)
            if (start < 0 || end <= start || start >= spanned.length) return@forEach
            if (span.letterSpacingBefore > before[start]) before[start] = span.letterSpacingBefore
            val lastIndex = end - 1
            if (lastIndex in after.indices && span.letterSpacingAfter > after[lastIndex]) {
                after[lastIndex] = span.letterSpacingAfter
            }
        }
        for (index in before.indices) {
            if (before[index] <= 0f && after[index] <= 0f) continue
            spanned.setSpan(
                BoundarySpacingSpan(before[index], after[index]),
                index,
                index + 1,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
        matchSpacingBefore = before
        matchSpacingAfter = after
    }

    /**
     * 段落首行的缩进长度；没有缩进（标题、用户把缩进设为 0、非段落开头）时返回 0。
     */
    private fun paragraphIndentLength(text: CharSequence, isTitle: Boolean): Int {
        if (isTitle) return 0
        val indent = paragraphIndent
        if (indent.isEmpty() || text.length <= indent.length) return 0
        return if (text.startsWith(indent)) indent.length else 0
    }

    /**
     * 九宫格"强制"策略：把左右邻字向外推开的宽度。
     *
     * 目标：背景照旧向外包裹（外扩量 = 四角厚度 + 间距），但邻字与背景边缘之间保留一个**正文字距**，
     * 于是邻字要向外让出的量 = 外扩量 + 正文字距 − 邻字与匹配区之间本来已有的空隙。
     * 加宽加在邻字自己的推进量上，因此断行与两端对齐都会按真实宽度处理，剩下的文字仍然整齐。
     *
     * 让出的距离由**背景元素自身**决定（四角厚度 + 间距），不再固定为一个字宽：间距调大时邻字会被
     * 推得更远，背景始终完整地包住匹配文字。
     *
     * 段首缩进是例外：此时左邻字就是段落自己的缩进。缩进是段落必需的排版空间，不能按"邻字已有空隙"
     * 抵扣（抵扣后背景的左侧边缘会压进缩进里，这一段看上去缩进比别的段落小）。改为**按外扩量把缩进
     * 后的文字整体右移**：缩进的让出量写进 [NeighborPush.indentAdd]，背景边缘正好落在缩进后的文字
     * 起始位置，且与匹配文字的距离保持不变。
     *
     * 另一种"行首没有邻字"的情况同理：匹配从本行第一列开始（标题左对齐时最常见，行首右边就是正文列
     * 左边界），左侧没有列可以加宽。此时若该行确实顶着正文列左边界（[lineStartAligned]），把外扩量
     * 记进 [NeighborPush.lineStartAdd]，由调用方加到整行的起始偏移上——背景左侧边缘落在文字起始位置，
     * 不会溢出到页边距里被裁掉。居中的行不需要（外扩量落在行首外的空白里，视觉上本来就是完整的）。
     *
     * 行末是镜像情况：匹配到本行最后一列（标题右对齐时最常见，行末左边就是正文列右边界），右侧没有
     * 列可以加宽。此时若该行确实顶着正文列右边界（[lineEndAligned]），把外扩量记进
     * [NeighborPush.lineEndSub]，由调用方从整行的起始偏移里扣掉——背景右侧边缘落在文字结束位置。
     */
    private fun computeNeighborPush(
        text: CharSequence,
        segments: List<BleedSegment>,
        textPaint: TextPaint,
        /** 段落首行的缩进长度（0 = 无缩进），左邻字落在缩进里时改用"整段右移" */
        indentLength: Int = 0,
        /** 该行文字是否紧贴正文列左边界（行首匹配时要把整行右移，见 [NeighborPush.lineStartAdd]） */
        lineStartAligned: Boolean = false,
        /** 该行文字是否紧贴正文列右边界（行末匹配时要把整行左移，见 [NeighborPush.lineEndSub]） */
        lineEndAligned: Boolean = false,
        advance: (Int) -> Float,
    ): NeighborPush? {
        if (segments.isEmpty()) return null
        val textSize = textPaint.textSize
        val bodySpacing = textPaint.letterSpacing * textSize
        val push = NeighborPush(FloatArray(text.length), FloatArray(text.length))
        val inkBounds = android.graphics.Rect()

        /** 邻字与匹配区之间已有的空隙：左侧看邻字的右侧空，右侧看邻字的左侧空 */
        fun bearing(index: Int, isLeftNeighbor: Boolean): Float {
            val char = text[index].toString()
            if (char.isBlank()) return advance(index)
            textPaint.getTextBounds(char, 0, char.length, inkBounds)
            return if (isLeftNeighbor) {
                (advance(index) - inkBounds.right).coerceAtLeast(0f)
            } else {
                (-inkBounds.left).toFloat().coerceAtLeast(0f)
            }
        }

        var applied = false
        segments.forEach { segment ->
            val bitmap = TextLine.getBgBitmap(segment.bgImage) ?: return@forEach
            val sides = TextLine.nineSliceSideWidth(
                bitmap,
                segment.npLeft,
                segment.npRight,
                textSize,
            )
            val spacingLeft = segment.spacingLeft * textSize
            val spacingRight = segment.spacingRight * textSize
            // 左侧：把匹配区连同背景一起往右挪，邻字不动
            if (segment.start > 0) {
                val index = segment.start - 1
                if (indentLength > 0 && index < indentLength) {
                    // 段首缩进：外扩量加在最后一个缩进字上，缩进后的文字整体右移，背景的左侧边缘
                    // 就落在缩进后的文字起始位置（与匹配文字的距离 = 外扩量，保持不变）
                    val extra = (sides[0] + spacingLeft).coerceAtLeast(0f)
                    if (extra > 0f) {
                        val target = indentLength - 1
                        push.widthAdd[target] = maxOf(push.widthAdd[target], extra)
                        push.indentAdd = maxOf(push.indentAdd, extra)
                        applied = true
                    }
                } else {
                    val size = (sides[0] + spacingLeft + bodySpacing - bearing(index, true))
                        .coerceAtLeast(0f)
                    if (size > 0f) {
                        push.widthAdd[index] = maxOf(push.widthAdd[index], size)
                        applied = true
                    }
                }
            } else if (lineStartAligned) {
                // 匹配从本行第一列开始（标题左对齐）：左侧没有列可以加宽，外扩量交给整行起始偏移，
                // 背景的左侧边缘就落在文字起始位置（与匹配文字的距离 = 外扩量，保持不变）
                val extra = (sides[0] + spacingLeft).coerceAtLeast(0f)
                if (extra > 0f) {
                    push.lineStartAdd = maxOf(push.lineStartAdd, extra)
                    applied = true
                }
            }
            // 右侧：加在匹配区最后一个字上（它后面的字才会被推开），因此记下要扣回背景的量
            if (segment.end < text.length) {
                val index = segment.end - 1
                val size = (sides[1] + spacingRight + bodySpacing - bearing(segment.end, false))
                    .coerceAtLeast(0f)
                if (size > 0f) {
                    push.widthAdd[index] = maxOf(push.widthAdd[index], size)
                    push.trimEnd[index] = maxOf(push.trimEnd[index], size)
                    applied = true
                }
            } else if (lineEndAligned) {
                // 匹配到本行最后一列（标题右对齐最常见）：右侧没有列可以加宽，外扩量从整行起始
                // 偏移里扣掉，背景的右侧边缘就落在文字结束位置（与匹配文字的距离 = 外扩量，保持不变）
                val extra = (sides[1] + spacingRight).coerceAtLeast(0f)
                if (extra > 0f) {
                    push.lineEndSub = maxOf(push.lineEndSub, extra)
                    applied = true
                }
            }
        }
        return push.takeIf { applied }
    }

    private fun measureTextSplit(
        text: String,
        widthsArray: FloatArray,
        start: Int = 0,
    ): Pair<ArrayList<String>, ArrayList<Float>> {
        val length = text.length
        var clusterCount = 0
        for (i in start..<start + length) {
            if (widthsArray[i] > 0) clusterCount++
        }
        val widths = ArrayList<Float>(clusterCount)
        val stringList = ArrayList<String>(clusterCount)
        var i = 0
        while (i < length) {
            val clusterBaseIndex = i++
            widths.add(widthsArray[start + clusterBaseIndex])
            while (i < length && widthsArray[start + i] == 0f && !isZeroWidthChar(text[i])) {
                i++
            }
            stringList.add(text.substring(clusterBaseIndex, i))
        }
        return stringList to widths
    }

    private fun isZeroWidthChar(char: Char): Boolean {
        val code = char.code
        return code == 8203 || code == 8204 || code == 8205 || code == 8288
    }

    /**
     * 已预编译正则的高亮规则，避免排版时重复编译 pattern。
     */
    private data class CompiledHighlightRule(
        val rule: HighlightRule,
        val regex: Regex,
    ) {
        /** 该规则的渲染样式快照，整章共享一个对象，命中只写数组引用 */
        val charStyle: CharStyle by lazy {
            val style = HighlightRuleStyle.from(rule)
            CharStyle(
                textColor = style.textColor,
                underlineMode = style.underlineMode,
                underlineColor = style.resolvedAccentColor,
                underlineWidth = style.underlineWidth,
                underlineOffset = style.underlineOffset,
                underlineSvgPath = style.underlineSvgPath,
                bgColor = style.bgColor,
                bgImage = style.bgImage,
                bgImageFit = style.bgImageFit,
                bgImageScale = style.bgImageScale,
                npLeft = style.npLeft,
                npTop = style.npTop,
                npRight = style.npRight,
                npBottom = style.npBottom,
                bgBleedMode = style.bgBleedMode,
                bgSpacingLeft = style.bgSpacingLeft,
                bgSpacingRight = style.bgSpacingRight,
                bgSpacingTop = style.bgSpacingTop,
                bgSpacingBottom = style.bgSpacingBottom,
                letterSpacingBefore = style.letterSpacingBefore,
                letterSpacingAfter = style.letterSpacingAfter,
                lineSpacingEnabled = style.lineSpacingEnabled,
                lineSpacingTop = style.lineSpacingTop,
                lineSpacingBottom = style.lineSpacingBottom,
                font = style.font,
            )
        }
    }

    /**
     * 正文高亮匹配结果。
     *
     * [starts] 保存每段 content 拼接后在全文中的起始偏移；
     * [styles] 为整章每字符样式数组，无任何命中时为 null；
     * [startAt] 返回指定 content 的全局起始偏移，供 setTypeText 定位切片。
     */
    private class BodyHighlightStyles(
        val styles: Array<CharStyle?>?,
        val starts: List<Int>,
    ) {
        fun startAt(contentIndex: Int): Int = starts.getOrElse(contentIndex) { 0 }

        /**
         * 取指定偏移起、指定长度的样式切片，该范围内无任何样式时返回 null。
         */
        fun stylesAt(offset: Int, length: Int): Array<CharStyle?>? {
            val source = styles ?: return null
            if (length <= 0 || offset >= source.size) return null
            val copyLength = minOf(length, source.size - offset)
            var hasStyle = false
            for (i in 0 until copyLength) {
                if (source[offset + i] != null) {
                    hasStyle = true
                    break
                }
            }
            if (!hasStyle) return null
            val result = arrayOfNulls<CharStyle>(length)
            for (i in 0 until copyLength) {
                source[offset + i]?.let { result[i] = it }
            }
            return result
        }
    }

    /** 判断规则是否对当前文本生效，同时检查书籍作用域、排版作用域、主题作用域和标题/正文作用域 */
    private fun HighlightRule.appliesTo(isTitle: Boolean, bookName: String, bookOrigin: String): Boolean {
        if (!matchesScope(bookName, bookOrigin)) return false
        if (!matchesLayout(layoutContext.layoutName)) return false
        if (!matchesTheme(layoutContext.night)) return false
        return when (targetScope) {
            HighlightRule.TARGET_TITLE -> isTitle
            HighlightRule.TARGET_BODY -> !isTitle
            else -> true
        }
    }

    //region 强制软件气泡

    /** 强制气泡解析结果：renderSrc 为气泡 URL 或原始 src，click 为从原始 option 中提取的点击脚本 */
    private data class ForcedBubbleResult(val renderSrc: String, val click: String?)

    /**
     * 尝试将非气泡图片源转换为 bubble://paragraph URL（仅返回 renderSrc）。
     * 当需要同时保留 click 时请使用 [tryParseForcedBubbleSrcWithClick]。
     */
    private fun tryParseForcedBubbleSrc(src: String): String = tryParseForcedBubbleSrcWithClick(src).renderSrc

    /**
     * 尝试将非气泡图片源转换为 bubble://paragraph URL，同时保留原始 click 脚本。
     *
     * 当本次排版的强制软件气泡开关开启时，检测图片源是否为段评入口
     * （如内联 SVG、特定 type/click 等），如果是则转换为软件气泡 URL，
     * 并将原始 option 中的 click/pclick 脚本保留到结果中。
     *
     * 已是气泡 URL 或开关关闭时返回原始 src 和 null click。
     */
    private fun tryParseForcedBubbleSrcWithClick(src: String): ForcedBubbleResult {
        // 包括未知版本/损坏元数据：卡片失败时保留 SVG，不能再猜成数字气泡。
        if (NativeReviewCard.hasMetadata(src)) return ForcedBubbleResult(src, null)
        // 1. dp: 协议 —— 由独立的 dpProtocolEnabled 控制（默认开启，无需打开强制软件气泡）
        if (src.startsWith(PARAGRAPH_BUBBLE_PREFIX, ignoreCase = true)) {
            if (!layoutContext.dpProtocolEnabled) return ForcedBubbleResult(src, null)
            return parseParagraphBubble(src)
        }
        // 2. 其他强制软件气泡 —— 由 forceSoftwareParagraphBubble 控制
        if (!layoutContext.forceSoftwareParagraphBubble) return ForcedBubbleResult(src, null)
        if (ParagraphBubbleRenderer.isBubbleSrc(src)) return ForcedBubbleResult(src, null)
        val urlMatcher = paramPattern.matcher(src)
        if (!urlMatcher.find()) return ForcedBubbleResult(src, null)
        val renderSrc = src.substring(0, urlMatcher.start())
        val optionStr = src.substring(urlMatcher.end())
        val option = GSON.fromJsonObject<Map<String, String>>(optionStr).getOrNull()
            ?: return ForcedBubbleResult(src, null)
        if (!isForcedBubbleCandidate(src, option)) return ForcedBubbleResult(src, null)
        val displayText = extractForcedBubbleDisplayText(src, renderSrc, option)
            ?: return ForcedBubbleResult(src, null)
        val status = option.valueIgnoreCase("status")?.takeIf { it.isNotBlank() } ?: "normal"
        val displayColor = extractForcedBubbleColor(src, renderSrc, option)
        val colorQuery = displayColor?.let { "&displayColor=${Uri.encode(it)}" }.orEmpty()
        val encodedText = Uri.encode(displayText)
        val encodedStatus = Uri.encode(status)
        val pclick = option.valueIgnoreCase("pclick")?.takeIf { it.isNotBlank() }
        val click = option.valueIgnoreCase("click")?.takeIf { it.isNotBlank() }
        val bubbleUrl = "bubble://paragraph?displayText=$encodedText&num=$encodedText&status=$encodedStatus$colorQuery" +
            bubbleBadgeQuery(src, option)
        return ForcedBubbleResult(io.legado.app.model.ParagraphReviewNavigator.preserveMarker(src, bubbleUrl), pclick ?: click)
    }

    /**
     * 解析 dp: 协议的段评气泡 src。
     *
     * 格式：dp:<count>,{"pclick":"...","status":"normal","displayColor":"..."}
     * - count 部分作为气泡显示文本的 fallback
     * - option JSON 中的 displayText/num/count 等优先作为显示文本
     * - pclick/click 保留为点击脚本
     */
    private fun parseParagraphBubble(src: String): ForcedBubbleResult {
        val result = io.legado.app.model.ParagraphBubbleSource.parse(src)
        return ForcedBubbleResult(result.renderSrc, result.click)
    }

    /** 将显式角标或已知旧 SVG 的配音标记带入内部 URL，保留原点击脚本。 */
    private fun bubbleBadgeQuery(src: String, option: Map<String, String>): String {
        val matcher = paramPattern.matcher(src)
        val sourcePart = if (matcher.find()) src.substring(0, matcher.start()) else src
        val svg = decodeDataSvg(sourcePart)
        val type = ParagraphBubbleTemplate.badgeType(option, svg)
        val badge = ParagraphBubbleTemplate.badgeText(option, svg)
        val marker = when {
            type > 0 -> "&badgeType=$type"
            badge.isNotEmpty() -> "&badgeText=${Uri.encode(badge)}"
            else -> return ""
        }
        val color = ParagraphBubbleTemplate.badgeColor(option)
        return marker + color?.let { "&badgeColor=${Uri.encode(it)}" }.orEmpty()
    }

    /** 判断图片源是否像段评气泡入口 */
    private fun isForcedBubbleCandidate(src: String, option: Map<String, String>): Boolean {
        val style = option.valueIgnoreCase("style")
        val styleText = style.equals("TEXT", ignoreCase = true)
        if (!style.isNullOrBlank() && !styleText) return false
        val type = option.valueIgnoreCase("type").orEmpty().lowercase()
        val knownType = type in FORCED_BUBBLE_TYPES
        val click = listOfNotNull(option.valueIgnoreCase("click"), option.valueIgnoreCase("pclick"))
            .joinToString(separator = "\n")
            .lowercase()
        val clickLike = click.contains("showcmt(") ||
            click.contains("showcomment(") ||
            click.contains("showreview(") ||
            click.contains("paragraph")
        val dataSvg = src.trimStart().startsWith("data:image/svg+xml", ignoreCase = true)
        return knownType || clickLike || (styleText && dataSvg)
    }

    /** 从图片源中提取气泡显示文本 */
    private fun extractForcedBubbleDisplayText(
        src: String,
        renderSrc: String,
        option: Map<String, String>,
    ): String? {
        listOf("displayText", "num", "\$num", "\${num}", "{{num}}", "count", "text", "label").forEach { key ->
            normalizeForcedBubbleText(option.valueIgnoreCase(key).orEmpty())?.let { return it }
        }
        listOf("click", "pclick", "js").forEach { key ->
            extractForcedBubbleTextFromScript(option.valueIgnoreCase(key).orEmpty())?.let { return it }
        }
        listOf(src, renderSrc).distinct().forEach { source ->
            FORCED_BUBBLE_DISPLAY_PARAM_REGEX.find(source)?.groupValues?.getOrNull(1)?.let {
                normalizeForcedBubbleText(Uri.decode(it))?.let { value -> return value }
            }
            val optionMatcher = paramPattern.matcher(source)
            val sourcePart = if (optionMatcher.find()) {
                source.substring(0, optionMatcher.start())
            } else {
                source
            }
            decodeDataSvg(sourcePart)
                ?.let { extractForcedBubbleTextFromSvg(it) }
                ?.let { return it }
        }
        return null
    }

    /** 从脚本中提取 createSvg 调用的 count 参数 */
    private fun extractForcedBubbleTextFromScript(script: String): String? {
        if (script.isBlank()) return null
        return FORCED_BUBBLE_CREATE_SVG_COUNT_REGEX.find(script)
            ?.groupValues
            ?.getOrNull(1)
            ?.let { normalizeForcedBubbleText(it) }
    }

    /** 从 SVG 中提取 <text> 标签内容 */
    private fun extractForcedBubbleTextFromSvg(svg: String): String? {
        val texts = FORCED_BUBBLE_TEXT_REGEX.findAll(svg)
            .mapNotNull { normalizeForcedBubbleText(it.groupValues[1]) }
            .toList()
        return texts.firstOrNull { text -> text.any { it.isDigit() } }
            ?: texts.singleOrNull()
            ?: texts.firstOrNull()
    }

    /** 从图片源中提取气泡颜色 */
    private fun extractForcedBubbleColor(
        src: String,
        renderSrc: String,
        option: Map<String, String>,
    ): String? {
        listOf("displayColor", "color", "\$color", "\${color}", "{{color}}").forEach { key ->
            normalizeForcedBubbleText(option.valueIgnoreCase(key).orEmpty())?.let { return it }
        }
        listOf(src, renderSrc).distinct().forEach { source ->
            FORCED_BUBBLE_COLOR_PARAM_REGEX.find(source)?.groupValues?.getOrNull(1)?.let {
                normalizeForcedBubbleText(Uri.decode(it))?.let { value -> return value }
            }
        }
        return null
    }

    /** 规范化气泡文本：去除 HTML 标签、trim、限制长度 */
    private fun normalizeForcedBubbleText(raw: String): String? = HtmlCompat.fromHtml(raw, HtmlCompat.FROM_HTML_MODE_LEGACY)
        .toString()
        .trim()
        .takeIf { it.isNotBlank() }
        ?.take(24)

    /** 解码 data:image/svg+xml URL */
    private fun decodeDataSvg(sourcePart: String): String? {
        if (!sourcePart.startsWith("data:image/svg+xml", ignoreCase = true)) return null
        return runCatching {
            if (sourcePart.contains(";base64,", ignoreCase = true)) {
                val base64 = sourcePart.substringAfter(";base64,")
                String(Base64.decode(base64, Base64.DEFAULT), Charsets.UTF_8)
            } else {
                Uri.decode(sourcePart.substringAfter(",", ""))
            }
        }.getOrNull()
    }

    private fun Map<String, String>.valueIgnoreCase(key: String): String? = entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value

    //endregion

    /**
     * 预处理段评气泡的 js 字段：扫描所有段落的 <img> 标签，
     * 对含 js 字段且可能是段评入口的 src，异步执行 JS 并用返回值替换原始 src。
     *
     * 执行失败时保持原 src 不变（走原有逻辑），不重试不缓存。
     */
    private suspend fun preprocessBubbleJs(contents: List<String>): List<String> {
        // 先移除已识别且隐藏的卡片，再计算正文换行与高亮偏移；原有空行仍然保留。
        val visible = contents.mapNotNull { content ->
            NativeReviewCardDisplayPolicy.filterHidden(
                content, nativeReviewSettings.showTypes, nativeReviewSettings.convertLegacySvg,
            )
        }
        // js 可能返回 dp: 协议结果，forceSoftwareParagraphBubble 关闭时仍需执行。
        val source = layoutContext.bookSource ?: return visible
        val jsSemaphore = Semaphore(BUBBLE_JS_MAX_CONCURRENCY)
        return coroutineScope {
            visible.map { content ->
                async { preprocessBubbleJsInText(content, source, jsSemaphore) }
            }.awaitAll()
        }
    }

    /**
     * 处理单个段落：找出所有含 js 字段的 img src，异步执行 JS，替换为 JS 返回值
     */
    private suspend fun preprocessBubbleJsInText(
        text: String,
        source: BaseSource,
        jsSemaphore: Semaphore,
    ): String {
        val matcher = AppPattern.imgPattern.matcher(text)
        // 收集需要处理的 (start, end, originalSrc)
        val tasks = mutableListOf<Triple<Int, Int, String>>()
        while (matcher.find()) {
            val originalSrc = matcher.group(1) ?: continue
            if (isJsBubbleSrc(originalSrc)) {
                tasks.add(Triple(matcher.start(1), matcher.end(1), originalSrc))
            }
        }
        if (tasks.isEmpty()) return text

        // 段落内多个 img 的 JS 执行同样受全局信号量限制，避免并发请求轰炸书源服务器
        val results = coroutineScope {
            tasks.map { (_, _, src) ->
                async {
                    currentCoroutineContext().ensureActive()
                    jsSemaphore.withPermit {
                        executeBubbleJs(src, source)
                    }
                }
            }.awaitAll()
        }

        var result = text
        for (i in tasks.indices.reversed()) {
            val (start, end, originalSrc) = tasks[i]
            val newRenderSrc = results[i]
            if (newRenderSrc != null && newRenderSrc != originalSrc) {
                val isDpResult = newRenderSrc.trimStart()
                    .startsWith(PARAGRAPH_BUBBLE_PREFIX, ignoreCase = true)
                // 开关关闭时只接受 dp: 协议结果；开关打开时全部接受
                if (!layoutContext.forceSoftwareParagraphBubble && !isDpResult) continue
                val urlMatcher = paramPattern.matcher(originalSrc)
                if (urlMatcher.find()) {
                    val optionStr = originalSrc.substring(urlMatcher.end())
                    result = result.substring(0, start) + "$newRenderSrc,$optionStr" +
                            result.substring(end)
                }
            }
        }
        return result
    }

    /**
     * 判断 img src 是否需要执行 js 字段：
     * - 已含 js 字段
     * - style=TEXT 或没有 style（参考强制气泡候选判断）
     */
    private fun isJsBubbleSrc(src: String): Boolean {
        if (NativeReviewCard.isNativeSource(src) || NativeReviewCard.hasMetadata(src)) return false
        val urlMatcher = paramPattern.matcher(src)
        if (!urlMatcher.find()) return false
        val optionStr = src.substring(urlMatcher.end())
        val option = GSON.fromJsonObject<Map<String, String>>(optionStr).getOrNull() ?: return false
        val js = option.valueIgnoreCase("js")?.takeIf { it.isNotBlank() } ?: return false
        // 必须是可能的段评入口：style=TEXT 或其他强信号
        val style = option.valueIgnoreCase("style")
        val styleText = style.equals("TEXT", ignoreCase = true)
        val type = option.valueIgnoreCase("type").orEmpty().lowercase()
        val knownType = type in FORCED_BUBBLE_TYPES
        val click = listOfNotNull(option.valueIgnoreCase("click"), option.valueIgnoreCase("pclick"))
            .joinToString(separator = "\n").lowercase()
        val clickLike = click.contains("showcmt(") ||
            click.contains("showcomment(") ||
            click.contains("showreview(") ||
            click.contains("paragraph")
        return styleText || knownType || clickLike
    }

    /**
     * 执行 js 字段，返回 JS 的执行结果（字符串）。
     * 执行失败或返回无效值时返回 null（保持原 src 不变）。
     */
    private suspend fun executeBubbleJs(
        src: String,
        source: BaseSource,
    ): String? {
        val urlMatcher = paramPattern.matcher(src)
        if (!urlMatcher.find()) return null
        val urlNoOption = src.substring(0, urlMatcher.start())
        val optionStr = src.substring(urlMatcher.end())
        val option = GSON.fromJsonObject<Map<String, String>>(optionStr).getOrNull() ?: return null
        val js = option.valueIgnoreCase("js")?.takeIf { it.isNotBlank() } ?: return null

        return try {
            val result = AnalyzeRule(book, source).apply {
                setCoroutineContext(currentCoroutineContext())
                setBaseUrl(bookChapter.url)
                setChapter(bookChapter)
            }.evalJS(js, urlNoOption)?.toString()
            // 过滤无效返回值，避免把 "undefined"/空串写进 src
            if (result.isNullOrBlank() || result == "undefined" || result == "null") null else result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.put("强制气泡JS执行失败: ${e.localizedMessage}", e)
            null
        }
    }

    private companion object {
        /** 气泡 js 执行的最大并发数，防止瞬时请求压垮书源服务器（见 preprocessBubbleJs 注释） */
        private const val BUBBLE_JS_MAX_CONCURRENCY = 2
        val FORCED_BUBBLE_TEXT_REGEX = Regex(
            """<text\b[^>]*>(.*?)</text>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        val FORCED_BUBBLE_DISPLAY_PARAM_REGEX = Regex(
            """(?:^|[?&,])(?:displayText|num|\${'$'}num|\${'$'}\{num\}|\{\{num\}\}|count|text|label)=([^&,\s]{1,48})""",
            RegexOption.IGNORE_CASE,
        )
        val FORCED_BUBBLE_COLOR_PARAM_REGEX = Regex(
            """(?:^|[?&,])(?:displayColor|color|\${'$'}color|\${'$'}\{color\}|\{\{color\}\})=([^&,\s]{1,32})""",
            RegexOption.IGNORE_CASE,
        )
        val FORCED_BUBBLE_CREATE_SVG_COUNT_REGEX = Regex(
            """createSvg2?\s*\((?:[^,)]*,){3}\s*([0-9]{1,8})""",
            RegexOption.IGNORE_CASE,
        )

        /** 宽高均小于该值的图片按文字内嵌（text）样式排版 */
        private const val SMALL_IMAGE_THRESHOLD_PX = 80
        const val PARAGRAPH_BUBBLE_PREFIX = "dp:"
        val FORCED_BUBBLE_TYPES = setOf(
            "qd",
            "fqpl",
            "fanqie",
            "cmt",
            "comment",
            "comments",
            "review",
            "paragraph",
            "paragraphcomment",
        )
    }
}
