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
 * 先测量所有文字，确认全卡可容纳才返回绘制计划；作者正文、群附加文案、本章说绝不
 * 裁切或省略。只有原 SVG 就是摘要的神评允许单行省略。头像由排版阶段可选加载，
 * 缺图时使用首字占位；点击保留原始 src，旧 SVG 沿用原图导出，独立载体按需导出 PNG。
 * Prepared 不分配卡片位图；头像失效的备用计划共用测量结果，不重新排版。
 */
object NativeReviewCardRenderer {
    private const val MAX_WIDTH = 8_192
    private const val MAX_HEIGHT = 32_768
    private const val MAX_PIXELS = 8_388_608L
    private const val RENDER_VERSION = "native-review-card/13"

    /** Measured draw plan. Its paint/layout snapshots are independent of subsequent reader changes. */
    class Prepared internal constructor(
        val size: Size,
        val cacheKey: String,
        private val isValid: () -> Boolean = { true },
        private val allocateBitmap: (Int, Int) -> Bitmap = { width, height ->
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        },
        /** Reuses this plan's layouts and font snapshots with initial-letter avatars. */
        val placeholderFallback: Prepared? = null,
        private val acquireDraw: (() -> ((Canvas) -> Unit)?)? = null,
        private val draw: (Canvas) -> Unit
    ) {
        private var invalidated = false

        private fun snapshotDraw(): ((Canvas) -> Unit)? {
            if (invalidated) return null
            val snapshot = if (acquireDraw != null) acquireDraw.invoke() else if (isValid()) draw else null
            if (snapshot == null) invalidated = true
            return snapshot
        }

        /**
         * Draws the measured plan without a full-card bitmap. False means nothing was drawn and the
         * caller may use the original SVG. Only native sources should allow the measured placeholder.
         * Avatar references are pinned and validated before touching the canvas. Drawing failures
         * propagate after restoring canvas state; a partially drawn destination cannot be retried.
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

        /** Creates a fresh exact-size bitmap; expired avatar snapshots return before allocation. */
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
                // Bitmap allocation is optional; do not keep a half-rendered image in the cache.
                bitmap?.recycle()
                null
            }
        }
    }

    /**
     * Returns null for bad metadata/geometry or any full-text clipping risk. [maxHeight] is a hard
     * bound, not a crop target. The supplied paint is never modified and no bitmap is allocated here.
     * [template] controls geometry and labels; full body/group/footer text is always preserved.
     * A null [typography] retains legacy paint/scale behavior. Otherwise all item sizes are absolute
     * sp converted using the caller's actual [scaledDensity]; template font scales are not reapplied.
     * Extra paragraph spacing uses [density], independently of the reader's font scaling.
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
        density: Float = 1f
    ): Prepared? {
        if (width !in 1..MAX_WIDTH || maxHeight <= 0 ||
            typography != null && (!scaledDensity.isFinite() || scaledDensity !in 0.5f..8f) ||
            !density.isFinite() || density !in 0.5f..8f ||
            !textPaint.textSize.isFinite() || textPaint.textSize !in 1f..512f ||
            !textPaint.textScaleX.isFinite() || textPaint.textScaleX !in 0.1f..10f ||
            !textPaint.textSkewX.isFinite() || textPaint.textSkewX !in -1f..1f ||
            !textPaint.letterSpacing.isFinite() || textPaint.letterSpacing !in 0f..2f
        ) return null
        val card = NativeReviewCard.parse(rawSrc) ?: return null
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

    // Identity is intentional: this snapshot owns weak references and must not be copied/equality-compared.
    private class Avatar(
        val initial: String,
        val bitmap: WeakReference<Bitmap>?,
        val centerX: Float,
        val centerY: Float,
        val radius: Float,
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
        val padding = ceil(bodyPaint.textSize * template.paddingEm).toInt()
        // Template gaps still define horizontal controls and the compatibility-only path.
        val gap = ceil(bodyPaint.textSize * template.gapEm).toInt()
        fun blockGap(paint: TextPaint): Int = if (typography == null) gap else
            paintItems[paint]?.let(::itemParagraphGap) ?: 0
        fun rowGap(parts: List<Pair<String, NativeReviewCardTypography.Item>>): Int =
            if (typography == null) gap else parts.filter { it.first.isNotBlank() }
                .maxOfOrNull { itemParagraphGap(it.second) } ?: 0
        val contentWidth = width - padding * 2
        if (contentWidth <= 0) return null
        val blocks = ArrayList<TextBlock>()
        val avatars = ArrayList<Avatar>()
        val rules = ArrayList<Float>()
        val decorations = ArrayList<Pair<Path, Paint>>()
        // The reference summary bubble reserves its top 20/1000 width for the upward pointer.
        val pointerHeight = if (card is NativeReviewCard.Review) width * 0.02f else 0f
        // Explicit item sizes are real SP, including the decorative label. Grow its band instead
        // of fitting text back to the old fixed band; an over-wide label rejects the whole plan.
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
            val spaceAfter = if (typography == null) gap else max(
                if (left.isNotBlank()) blockGap(leftPaint) else 0,
                if (right.isNotBlank()) blockGap(rightPaint) else 0,
            )
            advance(rowHeight, spaceAfter)
        }

        fun addText(text: CharSequence, paint: TextPaint = bodyPaint, singleLine: Boolean = false,
            paragraphAfter: Int = blockGap(paint)) {
            val content = trimBlankOuterLines(text)
            // Empty metadata is not a paragraph; keep deliberate blank lines inside real content.
            if (content.isBlank()) return
            val layout = layout(content, paint, contentWidth, singleLine)
            blocks.add(TextBlock(layout, padding.toFloat(), y))
            advance(layout.height, paragraphAfter)
        }

        // A single layout preserves the old inline geometry. Runs own float-sized font snapshots;
        // a wrapped line uses the largest requested line height among the items present on that line.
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
            val available = contentWidth - if (author) ceil(width * 0.24f).toInt() else 0
            if (!template.avatarVisibleFor(card.kind)) {
                require(available > 0)
                val title = layout(label, paint, available, false)
                blocks.add(TextBlock(title, padding.toFloat(), y))
                advance(title.height, blockGap(paint))
                return
            }
            val diameter = ceil(bodyPaint.textSize * 2f).toInt()
            val headerWidth = available - diameter - gap
            require(headerWidth > 0)
            val layout = layout(label, paint, headerWidth, false)
            val rowHeight = max(diameter, layout.height)
            val initial = if (name.isEmpty()) "评" else name.substring(0, name.offsetByCodePoints(0, 1))
            val avatarBitmap = avatarBitmaps[avatarUrl]?.takeUnless(Bitmap::isRecycled)
            avatars.add(
                Avatar(
                    initial = initial,
                    bitmap = avatarBitmap?.let(::WeakReference),
                    generationId = avatarBitmap?.generationId,
                    centerX = padding + diameter / 2f,
                    centerY = y + rowHeight / 2f,
                    radius = diameter / 2f,
                )
            )
            blocks.add(TextBlock(layout, (padding + diameter + gap).toFloat(), y + (rowHeight - layout.height) / 2f))
            advance(rowHeight, blockGap(paint))
        }

        val dividerThickness = template.divider.thicknessDp?.times(density) ?: 1f
        val dividerSpacing = template.divider.verticalSpacingDp?.times(density)
        fun divider() {
            if (dividerSpacing != null) {
                // Explicit spacing belongs to each side of the rule, in real display dp.
                rules.add(y + dividerSpacing + dividerThickness / 2f)
                y += dividerSpacing * 2f + dividerThickness
            } else if (typography == null) {
                // Thickness alone must not replace the compatibility path's historical gap.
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
                        paragraphAfter = rowGap(groupParts))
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
                        // Custom template labels remain literal and complete, including their placeholders.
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
                            paragraphAfter = rowGap(parts))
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
                // Preserve the original shape and shared corner clip at its natural size.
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
                // Compatibility-only callers retain the previous fitted decorative label.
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
        val radius = bodyPaint.textSize * template.cornerRadiusEm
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
            avatars.forEach { avatar ->
                val bitmap = avatar.bitmap?.get()?.takeUnless(Bitmap::isRecycled)
                append('|').append(bitmap?.let(System::identityHashCode) ?: 0)
                // Bitmap identity alone is insufficient: an in-place pixel update must invalidate
                // the full-card cache entry even when the avatar object is reused.
                append(':').append(avatar.generationId ?: 0)
            }
            // Formatted dates depend on the current year/timezone, not only the source payload.
            blocks.forEach { append('|').append(it.layout.text.toString().encodeUtf8().sha256().hex()) }
        }.encodeUtf8().sha256().hex()
        // Both variants share layouts and mutable drawing scratch objects, so serialize drawing.
        val drawLock = Any()
        fun drawCard(canvas: Canvas, pinnedAvatars: List<Bitmap?>) = synchronized(drawLock) {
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
            avatars.forEachIndexed { index, avatar ->
                // All references were pinned before the first canvas command. Cache eviction does
                // not recycle shared bitmaps, so a later weak-reference lookup is unnecessary.
                val bitmap = pinnedAvatars[index]
                if (bitmap == null) {
                    canvas.drawCircle(avatar.centerX, avatar.centerY, avatar.radius, avatarPaint)
                    val baseline = avatar.centerY + initialBaselineOffset
                    canvas.drawText(avatar.initial, avatar.centerX, baseline, initialPaint)
                } else {
                    val saved = canvas.save()
                    avatarClip.reset()
                    avatarClip.addCircle(avatar.centerX, avatar.centerY, avatar.radius, Path.Direction.CW)
                    canvas.clipPath(avatarClip)
                    val side = minOf(bitmap.width, bitmap.height)
                    val left = (bitmap.width - side) / 2
                    val top = (bitmap.height - side) / 2
                    avatarSource.set(left, top, left + side, top + side)
                    avatarDestination.set(
                        avatar.centerX - avatar.radius,
                        avatar.centerY - avatar.radius,
                        avatar.centerX + avatar.radius,
                        avatar.centerY + avatar.radius,
                    )
                    canvas.drawBitmap(bitmap, avatarSource, avatarDestination, avatarImagePaint)
                    canvas.restoreToCount(saved)
                }
            }
            blocks.forEach { block ->
                val saved = canvas.save()
                // The author ribbon label is appended last; body text must never be corner-clipped.
                if (author && block === blocks.last()) canvas.clipPath(cardClip)
                canvas.translate(block.x, block.y)
                block.layout.draw(canvas)
                canvas.restoreToCount(saved)
            }
        }
        val initials = List<Bitmap?>(avatars.size) { null }
        val placeholder = if (avatars.any { it.bitmap != null }) {
            Prepared(size, "$RENDER_VERSION:$key:placeholder") { drawCard(it, initials) }
        } else null
        return Prepared(size, "$RENDER_VERSION:$key", placeholderFallback = placeholder,
            acquireDraw = {
                // Keep every bitmap alive for the entire draw, including later avatars in a card.
                val pinned = avatars.map { it.bitmap?.get() }
                if (avatars.indices.all { index ->
                    val avatar = avatars[index]
                    val bitmap = pinned[index]
                    avatar.bitmap == null || bitmap != null && !bitmap.isRecycled &&
                        bitmap.generationId == avatar.generationId
                }) {
                    { canvas: Canvas -> drawCard(canvas, pinned) }
                } else null
            }, draw = { drawCard(it, initials) })
    }

    private class InlineSizeSpan(val paint: TextPaint, val spacing: Float) : MetricAffectingSpan() {
        override fun updateDrawState(paint: TextPaint) {
            paint.textSize = this.paint.textSize
            paint.color = this.paint.color
        }
        override fun updateMeasureState(paint: TextPaint) { paint.textSize = this.paint.textSize }
    }

    // StaticLayout measures this span before the ordinary full-height and fallback checks. A line
    // shared by several items takes their maximum requested height; the final line keeps glyph pad.
    private class InlineSpacingSpan : LineHeightSpan {
        override fun chooseHeight(text: CharSequence, start: Int, end: Int,
            spanstartv: Int, v: Int, fm: Paint.FontMetricsInt) {
            if (end >= text.length || text !is Spanned) return
            val present = text.getSpans(start, end, InlineSizeSpan::class.java).filter {
                text.getSpanStart(it) < end && text.getSpanEnd(it) > start
            }
            if (present.isEmpty() || present.all { it.spacing == 1f }) return
            // Like StaticLayout's multiplier, compact spacing may overlap neighboring line
            // boxes. Keep the last line unchanged above so its descenders still fit the card.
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
     * Replays measured baselines, adding space only after a real paragraph boundary. Reusing the
     * original line metrics avoids multiplying dp gaps by line spacing or adding font padding for
     * every paragraph. Zero internal spacing keeps the original text layout; spacing between
     * content blocks is handled separately by the explicit item after-gap policy.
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
        // Their effects are already captured in original's line metrics; do not apply them twice.
        content.getSpans(0, content.length, LineHeightSpan::class.java).forEach(content::removeSpan)
        content.setSpan(ParagraphLineHeightSpan(original, gaps), 0, content.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return StaticLayout.Builder.obtain(content, 0, content.length, original.paint, original.width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            // StaticLayout does not call LineHeightSpan for its synthetic trailing empty line.
            // Keep that line's original font padding; replayed lines already have top == ascent
            // and bottom == descent, so includePad adds nothing to their captured metrics.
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
        // Preserve indentation, trailing spaces and internal line separators byte for byte.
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
        // Normalize the locale snapshot to the primary locale supported on API 23.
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
        // Unbreakable glyphs and skewed/negative-advance paints can overrun narrow card bounds.
        for (line in 0 until result.lineCount) {
            require(result.getLineLeft(line) >= 0f && result.getLineRight(line) <= width + 0.5f)
        }
        return if (singleLine) result else withParagraphSpacing(result, paragraphGap)
    }

    /** Mirrors the SVG millisecond-date convention; nonnumeric display strings are already text. */
    internal fun displayTime(
        value: String,
        now: Date = Date(),
        zone: TimeZone = TimeZone.getDefault()
    ): String {
        if (!value.matches(Regex("[+-]?[0-9]+"))) return value
        val millis = value.toLong()
        // JavaScript Date's representable range; unsupported dates must use the original SVG.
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
