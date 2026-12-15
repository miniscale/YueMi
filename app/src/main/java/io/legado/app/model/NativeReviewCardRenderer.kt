package io.legado.app.model

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.MetricAffectingSpan
import android.text.style.LineHeightSpan
import android.text.TextUtils
import android.util.Size
import okio.ByteString.Companion.encodeUtf8
import java.lang.ref.WeakReference
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.ceil
import kotlin.math.max

/**
 * 使用阅读字体快照和主题颜色绘制卡片，不依赖正文的逐字排版或 SVG 内嵌字体。
 *
 * 先测量所有文字，确认当前整卡或分片可容纳才返回绘制计划；作者正文、群附加文案、本章说绝不
 * 裁切或省略。只有原 SVG 就是摘要的神评允许单行省略。头像由排版阶段可选加载，
 * 缺图时使用首字占位；点击保留原始 src，旧 SVG 沿用原图导出，独立载体按需导出 PNG。
 * Prepared 不分配卡片位图；头像失效的备用计划共用测量结果，不重新排版。
 */
object NativeReviewCardRenderer {
    private const val MAX_WIDTH = 8_192
    private const val MAX_HEIGHT = 32_768
    private const val MAX_PIXELS = 8_388_608L
    private const val RENDER_VERSION = "native-review-card/16"

    /** 已完成测量的绘制计划；其中的画笔和布局快照不受后续阅读设置变化影响。 */
    class Prepared internal constructor(
        val size: Size,
        val cacheKey: String,
        private val isValid: () -> Boolean = { true },
        private val allocateBitmap: (Int, Int) -> Bitmap = { width, height ->
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        },
        /** 使用同一测量结果和字体快照，仅把头像替换为首字占位图的备用计划。 */
        val placeholderFallback: Prepared? = null,
        private val acquireDraw: (() -> ((Canvas) -> Unit)?)? = null,
        private val bindAvatars: ((Map<String, Bitmap>) -> Prepared)? = null,
        /** 当前模板实际显示的头像地址，供可见卡片补载；不包含隐藏头像。 */
        val avatarUrls: List<String> = emptyList(),
        private val draw: (Canvas) -> Unit
    ) {
        /** 只绑定头像快照，复用文字布局、几何与绘制锁，不重新解析或测量。 */
        fun withAvatars(bitmaps: Map<String, Bitmap>): Prepared = bindAvatars?.invoke(bitmaps) ?: this

        private var invalidated = false

        private fun snapshotDraw(): ((Canvas) -> Unit)? {
            if (invalidated) return null
            val snapshot = if (acquireDraw != null) acquireDraw.invoke() else if (isValid()) draw else null
            if (snapshot == null) invalidated = true
            return snapshot
        }

        /**
         * 按测量计划直接绘制到目标区域，不预先生成整卡位图。返回 false 表示未绘制。
         * 已按原生尺寸排版的卡片应允许首字头像备用计划，避免回退原 SVG 改变比例。
         * 头像引用在访问画布前固定并校验，绘制异常会在恢复
         * 画布状态后继续抛出；目标画布一旦部分绘制就不能安全重试。
         */
        @Synchronized
        fun drawTo(canvas: Canvas, destination: RectF, allowPlaceholder: Boolean): Boolean {
            if (!destination.left.isFinite() || !destination.top.isFinite() ||
                !destination.right.isFinite() || !destination.bottom.isFinite() ||
                destination.width() <= 0f || destination.height() <= 0f
            ) return false
            val snapshot = snapshotDraw() ?: return allowPlaceholder &&
                placeholderFallback?.drawTo(canvas, destination, false) == true
            val saved = canvas.save()
            try {
                canvas.clipRect(destination)
                canvas.translate(destination.left, destination.top)
                canvas.scale(destination.width() / size.width, destination.height() / size.height)
                snapshot(canvas)
            } finally {
                canvas.restoreToCount(saved)
            }
            return true
        }

        /** 创建精确尺寸的新位图；头像快照失效时在分配位图前返回 null。 */
        @Synchronized
        fun render(): Bitmap? {
            if (invalidated) return null
            var bitmap: Bitmap? = null
            return try {
                val snapshot = snapshotDraw() ?: return null
                allocateBitmap(size.width, size.height).also {
                    bitmap = it
                    snapshot(Canvas(it))
                }
            } catch (_: Exception) {
                bitmap?.recycle()
                null
            } catch (_: OutOfMemoryError) {
                // 位图分配只是可选优化；失败后回收半成品，不能把不完整图片放入缓存。
                bitmap?.recycle()
                null
            }
        }
    }

    /**
     * 元数据、几何尺寸无效或全文存在裁切风险时返回 null。[maxHeight] 是硬上限，不是裁切目标。
     * 不修改传入画笔，也不在此阶段分配位图。[template] 控制几何与标签；正文、群文案和页尾始终完整保留。
     * [typography] 为 null 时沿用旧画笔和缩放行为；否则按调用者的 [scaledDensity] 将各项绝对 sp 转成像素，
     * 不再叠加模板字号缩放。额外段落间距使用 [density]，与阅读字号缩放相互独立。
     */
    fun prepare(
        rawSrc: String,
        width: Int,
        maxHeight: Int,
        textPaint: TextPaint,
        textColor: Int,
        bgColor: Int,
        template: NativeReviewCardTemplate.Config = NativeReviewCardTemplate.Config(),
        avatarBitmaps: Map<String, Bitmap> = emptyMap(),
        isNightTheme: Boolean = false,
        typography: NativeReviewCardTypography.Config? = null,
        scaledDensity: Float = 1f,
        density: Float = 1f,
        parsedSource: NativeReviewCard.ParsedSource? = NativeReviewCard.parseSource(rawSrc),
    ): Prepared? {
        if (width !in 1..MAX_WIDTH || maxHeight <= 0 ||
            typography != null && (!scaledDensity.isFinite() || scaledDensity !in 0.5f..8f) ||
            !density.isFinite() || density !in 0.5f..8f ||
            !textPaint.textSize.isFinite() || textPaint.textSize !in 1f..512f ||
            !textPaint.textScaleX.isFinite() || textPaint.textScaleX !in 0.1f..10f ||
            !textPaint.textSkewX.isFinite() || textPaint.textSkewX !in -1f..1f ||
            !textPaint.letterSpacing.isFinite() || textPaint.letterSpacing !in 0f..2f
        ) return null
        val card = parsedSource?.takeIf { it.rawSrc == rawSrc }?.card ?: return null
        return try {
            measure(
                card, rawSrc, width, minOf(maxHeight, MAX_HEIGHT), textPaint, textColor, bgColor,
                template, avatarBitmaps, isNightTheme, typography, scaledDensity, density
            )
        } catch (_: Exception) {
            null
        }
    }

    private data class TextBlock(val layout: StaticLayout, val x: Float, val y: Float)

    // 这里刻意保持引用身份：快照持有弱引用，不应被复制或按值比较。
    private class Avatar(
        val initial: String,
        val url: String,
        val bitmap: WeakReference<Bitmap>?,
        val centerX: Float,
        val centerY: Float,
        val radius: Float,
        val cornerRadius: Float,
        val generationId: Int?
    )

    private fun measure(
        card: NativeReviewCard.Card,
        rawSrc: String,
        width: Int,
        maxHeight: Int,
        sourcePaint: TextPaint,
        textColor: Int,
        bgColor: Int,
        template: NativeReviewCardTemplate.Config,
        avatarBitmaps: Map<String, Bitmap>,
        isNightTheme: Boolean,
        typography: NativeReviewCardTypography.Config?,
        scaledDensity: Float,
        density: Float
    ): Prepared? {
        val styled = card is NativeReviewCard.AuthorSay || card is NativeReviewCard.ChapterSay
        val night = isNightTheme || (Color.red(bgColor) * 299 + Color.green(bgColor) * 587 +
            Color.blue(bgColor) * 114) / 1000 < 128
        val author = card is NativeReviewCard.AuthorSay
        fun themed(day: String, dark: String) = Color.parseColor(if (night) dark else day)
        val bodyColor = if (styled) {
            themed(if (author) "#505a51" else "#444444", "#c7c7cc")
        } else themed("#626552", "#c7c7cc")
        val titleColor = if (styled) {
            themed(if (author) "#4d5a4e" else "#333333", if (author) "#f2f2f7" else "#ffffff")
        } else textColor
        val detailColor = if (styled) {
            themed(if (author) "#39443a" else "#999999", if (author) "#aeaeb2" else "#8e8e93")
        } else mix(bgColor, textColor, 0.72f)
        val bodyItem = when (card) {
            is NativeReviewCard.Review -> if (card.kind == "godReview") NativeReviewCardTypography.Item.GOD_REVIEW_BODY else NativeReviewCardTypography.Item.AUTHOR_REVIEW_BODY
            is NativeReviewCard.AuthorSay -> NativeReviewCardTypography.Item.AUTHOR_SAY_BODY
            is NativeReviewCard.ChapterSay -> NativeReviewCardTypography.Item.CHAPTER_SAY_BODY
        }
        val titleItem = when (card) {
            is NativeReviewCard.Review -> if (card.kind == "godReview") NativeReviewCardTypography.Item.GOD_REVIEW_LABEL else NativeReviewCardTypography.Item.AUTHOR_REVIEW_LABEL
            is NativeReviewCard.AuthorSay -> NativeReviewCardTypography.Item.AUTHOR_SAY_TITLE
            is NativeReviewCard.ChapterSay -> NativeReviewCardTypography.Item.CHAPTER_SAY_TITLE
        }
        val detailItem = when (card) {
            is NativeReviewCard.AuthorSay -> NativeReviewCardTypography.Item.AUTHOR_SAY_REPLY
            is NativeReviewCard.ChapterSay -> NativeReviewCardTypography.Item.CHAPTER_SAY_TOTAL_COUNT
            is NativeReviewCard.Review -> bodyItem
        }
        fun itemSize(item: NativeReviewCardTypography.Item, oldSize: Float): Float =
            typography?.let { it[item].sizeSp * scaledDensity } ?: oldSize
        fun itemSpacing(item: NativeReviewCardTypography.Item): Float =
            typography?.get(item)?.lineSpacingMultiplier ?: 1f
        fun itemParagraphGap(item: NativeReviewCardTypography.Item): Int =
            ceil((typography?.get(item)?.paragraphSpacingDp ?: 0f) * density).toInt()
        val bodyPaint = snapshot(sourcePaint, bodyColor).apply {
            textSize = itemSize(bodyItem, sourcePaint.textSize * template.bodyTextScale)
        }
        val titlePaint = snapshot(bodyPaint, titleColor).apply {
            isFakeBoldText = true
            textSize = itemSize(titleItem, bodyPaint.textSize * template.titleTextScale)
        }
        val detailPaint = snapshot(bodyPaint, detailColor).apply {
            textSize = itemSize(detailItem, bodyPaint.textSize * template.detailTextScale)
        }
        val linkPaint = snapshot(bodyPaint, themed("#49986f", "#30d158")).apply {
            textSize = itemSize(NativeReviewCardTypography.Item.AUTHOR_SAY_GROUP_NUMBER, bodyPaint.textSize)
        }
        val likesPaint = snapshot(detailPaint, themed("#666666", "#aeaeb2")).apply {
            textSize = itemSize(NativeReviewCardTypography.Item.CHAPTER_SAY_LIKES, detailPaint.textSize)
        }
        val paintItems = java.util.IdentityHashMap<TextPaint, NativeReviewCardTypography.Item>().apply {
            put(bodyPaint, bodyItem)
            put(titlePaint, titleItem)
            put(detailPaint, detailItem)
            put(linkPaint, NativeReviewCardTypography.Item.AUTHOR_SAY_GROUP_NUMBER)
            put(likesPaint, NativeReviewCardTypography.Item.CHAPTER_SAY_LIKES)
        }
        fun itemColor(item: NativeReviewCardTypography.Item, fallback: Int): Int =
            template.textColors[item.jsonKey]?.resolve(night, fallback) ?: fallback
        fun itemPaint(item: NativeReviewCardTypography.Item, legacy: TextPaint): TextPaint =
            snapshot(legacy, itemColor(item, legacy.color)).apply {
                textSize = itemSize(item, legacy.textSize)
                paintItems[this] = item
            }
        fun layout(text: CharSequence, paint: TextPaint, available: Int, singleLine: Boolean): StaticLayout =
            NativeReviewCardRenderer.layout(text, paint, available, singleLine,
                paintItems[paint]?.let(::itemSpacing) ?: 1f,
                paintItems[paint]?.let(::itemParagraphGap) ?: 0)
        val appearance = template.appearanceFor(card.kind)
        val padding = ceil(bodyPaint.textSize * appearance.paddingEm).toInt()
        // 模板间距仍控制横向布局；未提供独立排版配置时也由它维持兼容路径。
        val gap = ceil(bodyPaint.textSize * appearance.gapEm).toInt()
        fun itemBottom(item: NativeReviewCardTypography.Item): Int =
            template.contentSpacing[item.jsonKey]?.bottomDp?.let { ceil(it * density).toInt() }
                ?: if (typography == null) gap else itemParagraphGap(item)
        fun itemTop(item: NativeReviewCardTypography.Item): Int =
            ceil((template.contentSpacing[item.jsonKey]?.topDp ?: 0f) * density).toInt()
        fun blockTop(paint: TextPaint): Int = paintItems[paint]?.let(::itemTop) ?: 0
        fun blockGap(paint: TextPaint): Int = paintItems[paint]?.let(::itemBottom)
            ?: if (typography == null) gap else 0
        fun rowTop(parts: List<Pair<String, NativeReviewCardTypography.Item>>): Int =
            parts.filter { it.first.isNotBlank() }.maxOfOrNull { itemTop(it.second) } ?: 0
        fun rowGap(parts: List<Pair<String, NativeReviewCardTypography.Item>>): Int =
            parts.filter { it.first.isNotBlank() }.maxOfOrNull { itemBottom(it.second) } ?: 0
        val contentWidth = width - padding * 2
        if (contentWidth <= 0) return null
        val blocks = ArrayList<TextBlock>()
        val avatars = ArrayList<Avatar>()
        val rules = ArrayList<Float>()
        val decorations = ArrayList<Pair<Path, Paint>>()
        // 摘要气泡的参考 SVG 在顶部预留宽度的 20/1000 作为向上指针区域。
        val pointerHeight = if (card is NativeReviewCard.Review) width * 0.02f else 0f
        // 显式项字号按真实 SP 处理，装饰标签也一样；扩大标签带而不是压回旧固定高度，
        // 标签过宽时拒绝整张计划，避免后续绘制越界。
        val badgePaint = if (author && typography != null) {
            itemPaint(NativeReviewCardTypography.Item.AUTHOR_SAY_RIBBON_BADGE,
                snapshot(titlePaint, Color.WHITE))
        } else null
        val badgeLayout = badgePaint?.let {
            layout("作家说", it, ceil(it.measureText("作家说")).toInt().coerceAtLeast(1), false)
        }
        val normalBandWidth = width * 0.232472f
        val normalBandHeight = width * 0.057827f
        val badgeBandWidth = badgeLayout?.let { max(normalBandWidth, it.width * (0.232472f / 0.20f)) }
            ?: normalBandWidth
        val badgeBandHeight = badgeLayout?.let { max(normalBandHeight, it.height.toFloat()) }
            ?: normalBandHeight
        require(badgeBandWidth <= width)
        var y = padding + pointerHeight
        var trailingGap = 0
        fun advance(height: Int, spaceAfter: Int) {
            y += height + spaceAfter
            trailingGap = spaceAfter
            require(y - trailingGap + padding <= maxHeight)
        }
        if (badgeBandWidth > normalBandWidth || badgeBandHeight > normalBandHeight) {
            val bandGap = if (typography == null) gap else
                itemParagraphGap(NativeReviewCardTypography.Item.AUTHOR_SAY_RIBBON_BADGE)
            y = max(y, badgeBandHeight + bandGap)
        }

        fun addPair(left: String, right: String, leftPaint: TextPaint, rightPaint: TextPaint, thumb: Boolean = false) {
            y += max(if (left.isNotBlank()) blockTop(leftPaint) else 0,
                if (right.isNotBlank()) blockTop(rightPaint) else 0)
            val iconWidth = if (thumb) bodyPaint.textSize else 0f
            val rightWidth = ceil(rightPaint.measureText(right)).toInt().coerceAtLeast(1)
            val leftWidth = contentWidth - rightWidth - gap - ceil(iconWidth).toInt()
            require(leftWidth > 0)
            val leftLayout = layout(left, leftPaint, leftWidth, false)
            val rightLayout = layout(right, rightPaint, rightWidth, false)
            val rowHeight = max(leftLayout.height, rightLayout.height)
            blocks.add(TextBlock(leftLayout, padding.toFloat(), y))
            val rightX = (width - padding - rightWidth).toFloat()
            blocks.add(TextBlock(rightLayout, rightX, y))
            if (thumb) {
                val x = rightX - iconWidth - gap / 2f
                val top = y + (rowHeight - iconWidth) / 2f
                val s = iconWidth / 24f
                val path = Path().apply {
                    moveTo(x + 3*s, top + 10*s); lineTo(x + 7*s, top + 10*s)
                    lineTo(x + 7*s, top + 21*s); lineTo(x + 3*s, top + 21*s); close()
                    moveTo(x + 9*s, top + 10*s); lineTo(x + 14*s, top + 3*s)
                    lineTo(x + 16*s, top + 4*s); lineTo(x + 15*s, top + 10*s)
                    lineTo(x + 21*s, top + 10*s); lineTo(x + 19*s, top + 21*s)
                    lineTo(x + 9*s, top + 21*s); close()
                }
                decorations.add(path to Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = rightPaint.color; style = Paint.Style.STROKE; strokeWidth = max(1f, s * 1.5f)
                    strokeJoin = Paint.Join.ROUND
                })
            }
            val spaceAfter = max(
                if (left.isNotBlank()) blockGap(leftPaint) else 0,
                if (right.isNotBlank()) blockGap(rightPaint) else 0,
            )
            advance(rowHeight, spaceAfter)
        }

        fun addText(text: CharSequence, paint: TextPaint = bodyPaint, singleLine: Boolean = false,
            paragraphAfter: Int = blockGap(paint), paragraphBefore: Int = blockTop(paint)) {
            val content = trimBlankOuterLines(text)
            // 空元数据不算段落；真实内容内部有意保留的空行不能被这里清掉。
            if (content.isBlank()) return
            y += paragraphBefore
            val layout = layout(content, paint, contentWidth, singleLine)
            blocks.add(TextBlock(layout, padding.toFloat(), y))
            advance(layout.height, paragraphAfter)
        }

        // 单个布局保留旧的行内几何。每个片段携带独立字号快照；换行行高取该行所有片段的最大请求值。
        fun richText(parts: List<Pair<String, NativeReviewCardTypography.Item>>, legacy: TextPaint): CharSequence {
            val joined = parts.joinToString("") { it.first }
            if (parts.all { (_, item) -> itemSize(item, legacy.textSize) == legacy.textSize &&
                    itemColor(item, legacy.color) == legacy.color &&
                    itemSpacing(item) == 1f && itemParagraphGap(item) == 0 }) return joined
            val result = SpannableStringBuilder()
            parts.forEach { (text, item) ->
                if (text.isNotEmpty()) {
                    val start = result.length
                    result.append(text)
                    val paint = itemPaint(item, legacy)
                    result.setSpan(InlineSizeSpan(paint, itemSpacing(item)), start, result.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    val paragraphGap = itemParagraphGap(item)
                    if (paragraphGap > 0) result.setSpan(ParagraphGap(paragraphGap), start,
                        result.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            if (parts.any { itemSpacing(it.second) != 1f } && result.isNotEmpty()) {
                result.setSpan(InlineSpacingSpan(), 0, result.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            return result
        }

        fun addHeader(name: String, label: String, avatarUrl: String = "", paint: TextPaint = titlePaint) {
            y += blockTop(paint)
            val available = contentWidth - if (author) ceil(width * 0.24f).toInt() else 0
            if (!template.avatarVisibleFor(card.kind)) {
                require(available > 0)
                val title = layout(label, paint, available, false)
                blocks.add(TextBlock(title, padding.toFloat(), y))
                advance(title.height, blockGap(paint))
                return
            }
            val style = template.avatars[card.kind]
            val diameter = style?.sizeDp?.times(density) ?: ceil(bodyPaint.textSize * 2f)
            val avatarGap = style?.gapDp?.times(density) ?: gap.toFloat()
            val cornerRadius = (style?.cornerRadiusDp?.times(density) ?: (diameter / 2f))
                .coerceAtMost(diameter / 2f)
            val headerWidth = available - ceil(diameter + avatarGap).toInt()
            require(headerWidth > 0)
            val layout = layout(label, paint, headerWidth, false)
            val rowHeight = max(ceil(diameter).toInt(), layout.height)
            val initial = if (name.isEmpty()) "评" else name.substring(0, name.offsetByCodePoints(0, 1))
            avatars.add(
                Avatar(
                    initial = initial,
                    url = avatarUrl,
                    bitmap = null,
                    generationId = null,
                    centerX = padding + diameter / 2f,
                    centerY = y + rowHeight / 2f,
                    radius = diameter / 2f,
                    cornerRadius = cornerRadius,
                )
            )
            blocks.add(TextBlock(layout, padding + diameter + avatarGap, y + (rowHeight - layout.height) / 2f))
            advance(rowHeight, blockGap(paint))
        }

        val dividerThickness = template.divider.thicknessDp?.times(density) ?: 1f
        val dividerSpacing = template.divider.verticalSpacingDp?.times(density)
        fun divider() {
            if (dividerSpacing != null) {
                // 显式间距分别应用在分隔线两侧，单位是实际显示 dp。
                rules.add(y + dividerSpacing + dividerThickness / 2f)
                y += dividerSpacing * 2f + dividerThickness
            } else if (typography == null) {
                // 仅设置线宽不能替代兼容路径原有的历史间距。
                val extraThickness = (dividerThickness - 1f).coerceAtLeast(0f)
                rules.add(y + extraThickness / 2f)
                y += gap + extraThickness
            } else {
                rules.add(y + dividerThickness / 2f)
                y += dividerThickness
            }
        }

        when (card) {
            is NativeReviewCard.Review -> {
                val god = card.kind == "godReview"
                val labelPaint = itemPaint(titleItem, snapshot(titlePaint, Color.WHITE))
                val label = if (god) template.godReviewTitle else template.authorReviewTitle
                val inset = ceil(bodyPaint.textSize * 0.3f).toInt()
                val labelWidth = ceil(labelPaint.measureText(label)).toInt().coerceAtLeast(1)
                val labelLayout = layout(label, labelPaint, labelWidth, false)
                val labelBoxWidth = labelWidth + inset * 2
                val textWidth = contentWidth - labelBoxWidth - gap
                require(textWidth > 0)
                val textLayout = layout(card.text, itemPaint(bodyItem, bodyPaint), textWidth, god)
                val rowHeight = max(labelLayout.height, textLayout.height)
                val badgeTop = y
                val badge = Path().apply { addRoundRect(RectF(padding.toFloat(), badgeTop,
                    (padding + labelBoxWidth).toFloat(), badgeTop + labelLayout.height),
                    inset.toFloat(), inset.toFloat(), Path.Direction.CW) }
                decorations.add(badge to Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor(if (god) "#4CAF50" else "#869efe")
                })
                blocks.add(TextBlock(labelLayout, (padding + inset).toFloat(), badgeTop))
                blocks.add(TextBlock(textLayout, (padding + labelBoxWidth + gap).toFloat(), y))
                advance(rowHeight, rowGap(listOf(label to titleItem, card.text to bodyItem)))
            }
            is NativeReviewCard.AuthorSay -> {
                addHeader(card.authorName, NativeReviewCardTemplate.format(
                    template.authorSayTitle, mapOf("authorName" to card.authorName)), card.avatarUrl,
                    itemPaint(NativeReviewCardTypography.Item.AUTHOR_SAY_TITLE, titlePaint))
                addText(card.text, itemPaint(NativeReviewCardTypography.Item.AUTHOR_SAY_BODY, bodyPaint))
                if (card.groups.isNotEmpty()) addText("欢迎加入本作品书友群",
                    itemPaint(NativeReviewCardTypography.Item.AUTHOR_SAY_GROUP_INTRO, bodyPaint))
                card.groups.forEach { group ->
                    val groupParts = listOf(
                        group.name to NativeReviewCardTypography.Item.AUTHOR_SAY_GROUP_NAME,
                        (if (group.tips.isEmpty()) "" else "(${group.tips})") to NativeReviewCardTypography.Item.AUTHOR_SAY_GROUP_TIPS
                    )
                    addText(richText(groupParts, bodyPaint), snapshot(bodyPaint, bodyPaint.color),
                        paragraphAfter = rowGap(groupParts), paragraphBefore = rowTop(groupParts))
                    if (group.number.isNotEmpty()) addText(NativeReviewCardTemplate.format(
                        template.groupNumber, mapOf("number" to group.number)),
                        itemPaint(NativeReviewCardTypography.Item.AUTHOR_SAY_GROUP_NUMBER, linkPaint))
                }
                if (card.replyCount > 0) addText(NativeReviewCardTemplate.format(
                    template.replyCount, mapOf("replyCount" to card.replyCount.toString())),
                    itemPaint(NativeReviewCardTypography.Item.AUTHOR_SAY_REPLY, detailPaint))
                val footer = trimBlankOuterLines(card.footer).toString()
                if (footer.isNotBlank()) addText(
                    (if (card.authorName.isEmpty()) "" else "${card.authorName}：") + footer,
                    itemPaint(NativeReviewCardTypography.Item.AUTHOR_SAY_FOOTER, detailPaint))
            }
            is NativeReviewCard.ChapterSay -> {
                val total = if (card.totalCount > 9_999) "9999+" else card.totalCount.toString()
                addPair(NativeReviewCardTemplate.format(template.chapterSayTitle,
                    mapOf("totalCount" to card.totalCount.toString())), "${total}条评论 ❯",
                    itemPaint(NativeReviewCardTypography.Item.CHAPTER_SAY_TITLE, titlePaint),
                    itemPaint(NativeReviewCardTypography.Item.CHAPTER_SAY_TOTAL_COUNT, detailPaint))
                card.reviews.forEachIndexed { index, review ->
                    if (index > 0) divider()
                    addHeader(review.userName, review.userName, review.avatarUrl,
                        itemPaint(NativeReviewCardTypography.Item.CHAPTER_SAY_USER_NAME, titlePaint))
                    addText(review.text, itemPaint(NativeReviewCardTypography.Item.CHAPTER_SAY_BODY, bodyPaint))
                    val date = displayTime(review.createTime)
                    val details = if (date.isEmpty()) template.reviewDetailsNoTime else template.reviewDetails
                    val defaults = NativeReviewCardTemplate.Config()
                    val defaultDetails = if (date.isEmpty()) defaults.reviewDetailsNoTime else defaults.reviewDetails
                    val count = review.agreeAmount.toString()
                    if (details == defaultDetails) {
                        addPair(date, count,
                            itemPaint(NativeReviewCardTypography.Item.CHAPTER_SAY_TIME, detailPaint),
                            itemPaint(NativeReviewCardTypography.Item.CHAPTER_SAY_LIKES, likesPaint), thumb = true)
                    } else {
                        // 自定义详情模板的固定文字和占位符均按原样完整保留，随后只替换允许的占位符值。
                        val parts = ArrayList<Pair<String, NativeReviewCardTypography.Item>>()
                        val token = Regex("\\$\\{(time|agreeAmount)\\}")
                        var offset = 0
                        token.findAll(details).forEach { match ->
                            parts.add(details.substring(offset, match.range.first) to NativeReviewCardTypography.Item.CHAPTER_SAY_TIME)
                            parts.add(if (match.groupValues[1] == "time") {
                                date to NativeReviewCardTypography.Item.CHAPTER_SAY_TIME
                            } else {
                                count to NativeReviewCardTypography.Item.CHAPTER_SAY_LIKES
                            })
                            offset = match.range.last + 1
                        }
                        parts.add(details.substring(offset) to NativeReviewCardTypography.Item.CHAPTER_SAY_TIME)
                        addText(richText(parts, detailPaint), snapshot(detailPaint, detailPaint.color),
                            paragraphAfter = rowGap(parts), paragraphBefore = rowTop(parts))
                    }
                }
            }
        }
        if (author) {
            val w = width.toFloat()
            val scaleX = badgeBandWidth / normalBandWidth
            val scaleY = badgeBandHeight / normalBandHeight
            fun ribbonX(fraction: Float) = if (scaleX == 1f) w * fraction else w + (w * fraction - w) * scaleX
            fun ribbonY(fraction: Float) = if (scaleY == 1f) w * fraction else w * fraction * scaleY
            val ribbon = Path().apply {
                moveTo(ribbonX(0.767528f), 0f)
                // 按原始尺寸保留飘带形状及其与卡片共用的圆角裁剪关系。
                lineTo(w, 0f)
                lineTo(w, ribbonY(0.057683f))
                lineTo(ribbonX(0.815652f), ribbonY(0.057827f))
                cubicTo(ribbonX(0.775814f), ribbonY(0.046159f), ribbonX(0.786328f), ribbonY(0.016096f),
                    ribbonX(0.767528f), 0f)
                close()
            }
            decorations.add(ribbon to Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(ribbonX(0.767528f), 0f, w, ribbonY(0.057827f),
                    Color.rgb(139, 171, 245), Color.rgb(104, 133, 218), Shader.TileMode.CLAMP)
            })
            val ribbonPaint = badgePaint ?: itemPaint(NativeReviewCardTypography.Item.AUTHOR_SAY_RIBBON_BADGE,
                snapshot(titlePaint, Color.WHITE)).apply { textSize *= 0.8f }
            val ribbonWidth = ceil(w * 0.20f * scaleX).toInt().coerceAtLeast(1)
            if (badgePaint == null) {
                // 仅走兼容参数的调用者继续使用旧的装饰标签自适应逻辑。
                val metrics = ribbonPaint.fontMetrics
                ribbonPaint.textSize *= minOf(
                    1f,
                    ribbonWidth / ribbonPaint.measureText("作家说").coerceAtLeast(1f),
                    normalBandHeight / (metrics.bottom - metrics.top).coerceAtLeast(1f),
                ) * 0.95f
            }
            val ribbonText = badgeLayout ?: layout("作家说", ribbonPaint, ribbonWidth, false)
            require(ribbonText.lineCount == 1)
            blocks.add(TextBlock(ribbonText, ribbonX(0.80f) + (ribbonWidth - ribbonPaint.measureText("作家说")) / 2f,
                max(0f, (badgeBandHeight - ribbonText.height) / 2f)))
        }
        val height = ceil(y - trailingGap + padding).toInt()
        if (height !in 1..maxHeight || width.toLong() * height > MAX_PIXELS) return null
        val size = Size(width, height)
        val defaultSurfaceColor = themed(if (styled) "#e6ecda" else "#eaeede", "#2c2c2e")
        val surfaceColor = template.cardBackground[card.kind]?.resolve(night, defaultSurfaceColor) ?: defaultSurfaceColor
        val surfacePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = surfaceColor }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (styled) mix(surfaceColor, titleColor, 0.10f) else surfaceColor
            style = Paint.Style.STROKE
            strokeWidth = 1f
        }
        val dividerPaint = Paint(borderPaint).apply {
            color = template.divider.color.resolve(night, borderPaint.color)
            strokeWidth = dividerThickness
        }
        val avatarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (styled) themed("#eef2df", "#3a3a3c") else mix(bgColor, textColor, 0.13f)
        }
        val avatarImagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val avatarClip = Path()
        val avatarSource = Rect()
        val avatarDestination = RectF()
        val initialPaint = snapshot(bodyPaint, titleColor).apply { textAlign = Paint.Align.CENTER }
        val initialMetrics = initialPaint.fontMetrics
        val initialBaselineOffset = -(initialMetrics.ascent + initialMetrics.descent) / 2f
        val radius = bodyPaint.textSize * appearance.cornerRadiusEm
        val bounds = RectF(0.5f, pointerHeight + 0.5f, width - 0.5f, height - 0.5f)
        val cardClip = Path().apply {
            addRoundRect(RectF(0f, pointerHeight, width.toFloat(), height.toFloat()),
                radius, radius, Path.Direction.CW)
        }
        val pointer = if (pointerHeight > 0f) Path().apply {
            moveTo(width * 0.18f, pointerHeight + 1f)
            lineTo(width * 0.20f, 0f)
            lineTo(width * 0.22f, pointerHeight + 1f)
            close()
        } else null
        val key = buildString {
            append(RENDER_VERSION).append('|').append(rawSrc.encodeUtf8().sha256().hex())
            // 同源分片可能文字和尺寸完全相同，但正文、群介绍和页尾适用不同样式。
            if (card is NativeReviewCard.AuthorSay) {
                append("|author:").append(card.text.length).append(':').append(card.groups.size)
                append(':').append(card.replyCount).append(':').append(card.footer.length)
            }
            append('|').append(template.toJson().encodeUtf8().sha256().hex())
            append('|').append(typography?.toJson()?.encodeUtf8()?.sha256()?.hex() ?: "legacy")
            if (typography != null) append('|').append(scaledDensity)
            append('|').append(density)
            append('|').append(width).append('x').append(height)
            append('|').append(textColor).append('|').append(bgColor).append('|').append(isNightTheme)
            append('|').append(System.identityHashCode(bodyPaint.typeface))
            append('|').append(bodyPaint.textSize).append('|').append(bodyPaint.textScaleX)
            append('|').append(bodyPaint.textSkewX).append('|').append(bodyPaint.letterSpacing)
            append('|').append(bodyPaint.flags).append('|').append(bodyPaint.fontFeatureSettings)
            append('|').append(bodyPaint.textLocale.toLanguageTag())
            append('|').append(bodyPaint.isElegantTextHeight).append('|').append(bodyPaint.hinting)
            // 格式化日期还依赖当前年份和时区，不能只用源数据作为缓存键。
            blocks.forEach { append('|').append(it.layout.text.toString().encodeUtf8().sha256().hex()) }
        }.encodeUtf8().sha256().hex()
        // 两种计划共享布局和可变绘制临时对象，因此绘制过程必须串行化。
        val drawLock = Any()
        fun drawCard(canvas: Canvas, pinnedAvatars: List<Bitmap?>, snapshots: List<Avatar>) = synchronized(drawLock) {
            pointer?.let { canvas.drawPath(it, surfacePaint) }
            canvas.drawPath(cardClip, surfacePaint)
            canvas.drawRoundRect(bounds, radius, radius, borderPaint)
            val ruleLength = contentWidth * (template.divider.lengthRatio ?: 1f)
            if (dividerThickness > 0f && ruleLength > 0f) rules.forEach { rule ->
                canvas.drawLine((width - ruleLength) / 2f, rule, (width + ruleLength) / 2f, rule, dividerPaint)
            }
            val decorationSaved = canvas.save()
            canvas.clipPath(cardClip)
            decorations.forEach { (path, paint) -> canvas.drawPath(path, paint) }
            canvas.restoreToCount(decorationSaved)
            snapshots.forEachIndexed { index, avatar ->
                // 第一条画布指令前已固定全部头像引用。缓存淘汰不会回收共享位图，因此后续无需再次读取弱引用。
                val bitmap = pinnedAvatars[index]
                avatarDestination.set(
                    avatar.centerX - avatar.radius,
                    avatar.centerY - avatar.radius,
                    avatar.centerX + avatar.radius,
                    avatar.centerY + avatar.radius,
                )
                avatarClip.reset()
                if (avatar.cornerRadius == avatar.radius) {
                    avatarClip.addCircle(avatar.centerX, avatar.centerY, avatar.radius, Path.Direction.CW)
                } else {
                    avatarClip.addRoundRect(avatarDestination, avatar.cornerRadius, avatar.cornerRadius, Path.Direction.CW)
                }
                val saved = canvas.save()
                // 图片与首字占位共享裁剪，小头像也不能让占位文字溢出。
                canvas.clipPath(avatarClip)
                if (bitmap == null) {
                    if (avatar.cornerRadius == avatar.radius) {
                        canvas.drawCircle(avatar.centerX, avatar.centerY, avatar.radius, avatarPaint)
                    } else {
                        canvas.drawRoundRect(avatarDestination, avatar.cornerRadius, avatar.cornerRadius, avatarPaint)
                    }
                    val baseline = avatar.centerY + initialBaselineOffset
                    canvas.drawText(avatar.initial, avatar.centerX, baseline, initialPaint)
                } else {
                    val side = minOf(bitmap.width, bitmap.height)
                    val left = (bitmap.width - side) / 2
                    val top = (bitmap.height - side) / 2
                    avatarSource.set(left, top, left + side, top + side)
                    canvas.drawBitmap(bitmap, avatarSource, avatarDestination, avatarImagePaint)
                }
                canvas.restoreToCount(saved)
            }
            blocks.forEach { block ->
                val saved = canvas.save()
                // 作者飘带标签最后追加；正文必须始终避免被卡片圆角裁掉。
                if (author && block === blocks.last()) canvas.clipPath(cardClip)
                canvas.translate(block.x, block.y)
                block.layout.draw(canvas)
                canvas.restoreToCount(saved)
            }
        }
        fun bind(bitmaps: Map<String, Bitmap>): Prepared {
            val snapshots = avatars.map { slot ->
                val bitmap = bitmaps[slot.url]?.takeUnless(Bitmap::isRecycled)
                Avatar(slot.initial, slot.url, bitmap?.let(::WeakReference), slot.centerX, slot.centerY,
                    slot.radius, slot.cornerRadius, bitmap?.generationId)
            }
            val avatarKey = buildString {
                append(key)
                snapshots.forEach { avatar ->
                    append('|').append(avatar.bitmap?.get()?.let(System::identityHashCode) ?: 0)
                    append(':').append(avatar.generationId ?: 0)
                }
            }.encodeUtf8().sha256().hex()
            val initials = List<Bitmap?>(snapshots.size) { null }
            val placeholder = if (snapshots.any { it.bitmap != null }) {
                Prepared(size, "$RENDER_VERSION:$avatarKey:placeholder") { drawCard(it, initials, snapshots) }
            } else null
            return Prepared(size, "$RENDER_VERSION:$avatarKey", placeholderFallback = placeholder,
                bindAvatars = ::bind,
                avatarUrls = snapshots.map { it.url }.filter { it.isNotBlank() }.distinct(),
                acquireDraw = {
                    val pinned = snapshots.map { it.bitmap?.get() }
                    if (snapshots.indices.all { index ->
                        val avatar = snapshots[index]
                        val bitmap = pinned[index]
                        avatar.bitmap == null || bitmap != null && !bitmap.isRecycled &&
                            bitmap.generationId == avatar.generationId
                    }) {
                        { canvas: Canvas -> drawCard(canvas, pinned, snapshots) }
                    } else null
                }) { drawCard(it, initials, snapshots) }
        }
        return bind(avatarBitmaps)
    }

    private class InlineSizeSpan(val paint: TextPaint, val spacing: Float) : MetricAffectingSpan() {
        override fun updateDrawState(paint: TextPaint) {
            paint.textSize = this.paint.textSize
            paint.color = this.paint.color
        }
        override fun updateMeasureState(paint: TextPaint) { paint.textSize = this.paint.textSize }
    }

    // StaticLayout 会在常规高度和回退检查前测量此 span。同一行包含多个项时取最大请求行高，
    // 最后一行保留字形留白，避免下行部位被截掉。
    private class InlineSpacingSpan : LineHeightSpan {
        override fun chooseHeight(text: CharSequence, start: Int, end: Int,
            spanstartv: Int, v: Int, fm: Paint.FontMetricsInt) {
            if (end >= text.length || text !is Spanned) return
            val present = text.getSpans(start, end, InlineSizeSpan::class.java).filter {
                text.getSpanStart(it) < end && text.getSpanEnd(it) > start
            }
            if (present.isEmpty() || present.all { it.spacing == 1f }) return
            // 与 StaticLayout 的倍数规则相同，紧凑行距可能让相邻行框重叠；最后一行保持原高度，
            // 确保下伸部仍能放进卡片。
            val currentHeight = fm.descent - fm.ascent
            val requested = present.maxOf { run ->
                val metrics = run.paint.fontMetricsInt
                ceil((metrics.descent - metrics.ascent) * run.spacing).toInt()
            }
            fm.descent += requested - currentHeight
            fm.bottom = max(fm.bottom, fm.descent)
        }
    }

    private class ParagraphGap(val pixels: Int)

    /**
     * 重放已测量的基线，只在真实段落边界后增加间距。复用原行指标，避免把 dp 间距再乘行距，
     * 也避免为每段重复增加字体留白。内部间距为零时保持原文本布局；内容块之间的间距由各项的显式
     * after-gap 策略单独处理。
     */
    private fun withParagraphSpacing(original: StaticLayout, defaultGap: Int): StaticLayout {
        val text = original.text
        val gaps = IntArray(original.lineCount)
        for (line in gaps.indices) {
            val end = original.getLineEnd(line)
            if (end <= 0 || end >= text.length || text[end - 1] != '\n') continue
            val inlineGap = if (text is Spanned) {
                text.getSpans(end - 1, end, ParagraphGap::class.java)
                    .filter { text.getSpanEnd(it) >= end }
                    .maxOfOrNull { it.pixels } ?: 0
            } else 0
            gaps[line] = max(defaultGap, inlineGap)
        }
        if (gaps.all { it == 0 }) return original
        val content = SpannableStringBuilder(text)
        // 这些 span 的效果已经写入原布局行指标，重建时不能再次应用。
        content.getSpans(0, content.length, LineHeightSpan::class.java).forEach(content::removeSpan)
        content.setSpan(ParagraphLineHeightSpan(original, gaps), 0, content.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return StaticLayout.Builder.obtain(content, 0, content.length, original.paint, original.width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            // StaticLayout 不会为合成的末尾空行调用 LineHeightSpan。
            // 保留该行原有字体留白；重放行的 top == ascent、bottom == descent，includePad 不会重复加高。
            .setIncludePad(true)
            .setLineSpacing(0f, 1f)
            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
            .build().also { spaced ->
                require(spaced.lineCount == original.lineCount)
                for (line in gaps.indices) {
                    require(spaced.getLineStart(line) == original.getLineStart(line) &&
                        spaced.getLineEnd(line) == original.getLineEnd(line))
                }
            }
    }

    private class ParagraphLineHeightSpan(
        private val original: StaticLayout,
        private val gaps: IntArray,
    ) : LineHeightSpan {
        override fun chooseHeight(text: CharSequence, start: Int, end: Int,
            spanstartv: Int, v: Int, fm: Paint.FontMetricsInt) {
            val line = original.getLineForOffset(start)
            val baseline = original.getLineBaseline(line)
            fm.ascent = original.getLineTop(line) - baseline
            fm.descent = original.getLineBottom(line) - baseline + gaps[line]
            fm.top = fm.ascent
            fm.bottom = fm.descent
        }
    }

    private fun trimBlankOuterLines(text: CharSequence): CharSequence {
        var first = 0
        while (first < text.length && text[first].isWhitespace()) first++
        if (first == text.length) return ""
        var start = first
        while (start > 0 && text[start - 1] != '\r' && text[start - 1] != '\n') start--
        var last = text.lastIndex
        while (last > first && text[last].isWhitespace()) last--
        var end = last + 1
        while (end < text.length && text[end] != '\r' && text[end] != '\n') end++
        // 保留缩进、行尾空格及内部换行符，不改动内容字节顺序。
        return if (start == 0 && end == text.length) text else text.subSequence(start, end)
    }

    private fun snapshot(source: TextPaint, color: Int) = TextPaint(source).apply {
        this.color = color
        style = Paint.Style.FILL
        textAlign = Paint.Align.LEFT
        shader = null
        colorFilter = null
        maskFilter = null
        pathEffect = null
        xfermode = null
        baselineShift = 0
        bgColor = Color.TRANSPARENT
        // 固化调用方的 locale 快照，兼容 API 23 支持的主要语言环境。
        textLocale = source.textLocale
        clearShadowLayer()
        isAntiAlias = true
    }

    private fun layout(text: CharSequence, paint: TextPaint, width: Int, singleLine: Boolean,
        lineSpacing: Float = 1f, paragraphGap: Int = 0): StaticLayout {
        val content = if (singleLine) {
            TextUtils.ellipsize(text.toString().replace('\n', ' ').replace('\r', ' '), paint, width.toFloat(), TextUtils.TruncateAt.END)
        } else text
        val result = StaticLayout.Builder.obtain(content, 0, content.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(true)
            .setLineSpacing(0f, lineSpacing)
            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
            .build()
        require(result.lineCount > 0 && result.getLineEnd(result.lineCount - 1) == content.length)
        if (singleLine) require(result.lineCount == 1)
        // 不可断开的字形及带倾斜或负字宽的画笔可能越过窄卡片边界，需逐行拒绝。
        for (line in 0 until result.lineCount) {
            require(result.getLineLeft(line) >= 0f && result.getLineRight(line) <= width + 0.5f)
        }
        return if (singleLine) result else withParagraphSpacing(result, paragraphGap)
    }

    /** 对齐 SVG 的毫秒时间约定；非数字显示串已是原文，直接返回，不再解析。 */
    internal fun displayTime(
        value: String,
        now: Date = Date(),
        zone: TimeZone = TimeZone.getDefault()
    ): String {
        if (!value.matches(Regex("[+-]?[0-9]+"))) return value
        val millis = value.toLong()
        // 遵守 JavaScript Date 可表示范围；不支持的日期应回退原 SVG。
        require(millis in -8_640_000_000_000_000L..8_640_000_000_000_000L)
        val date = Date(millis)
        val calendar = Calendar.getInstance(zone)
        calendar.time = now
        val currentYear = calendar.get(Calendar.YEAR)
        calendar.time = date
        val pattern = if (calendar.get(Calendar.YEAR) == currentYear) {
            "MM月dd日 HH:mm:ss"
        } else {
            "yyyy年MM月dd日 HH:mm:ss"
        }
        return SimpleDateFormat(pattern, Locale.CHINA).apply { timeZone = zone }.format(date)
    }

    private fun mix(background: Int, foreground: Int, ratio: Float): Int {
        fun channel(bg: Int, fg: Int) = (bg + (fg - bg) * ratio).toInt().coerceIn(0, 255)
        return Color.argb(
            255,
            channel(Color.red(background), Color.red(foreground)),
            channel(Color.green(background), Color.green(foreground)),
            channel(Color.blue(background), Color.blue(foreground))
        )
    }
}
