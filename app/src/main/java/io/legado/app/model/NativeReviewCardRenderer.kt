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
    private const val RENDER_VERSION = "native-review-card/8"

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
     * [template] controls only geometry and labels; full body/group/footer text is always preserved.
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
        isNightTheme: Boolean = false
    ): Prepared? {
        if (width !in 1..MAX_WIDTH || maxHeight <= 0 ||
            !textPaint.textSize.isFinite() || textPaint.textSize !in 1f..512f ||
            !textPaint.textScaleX.isFinite() || textPaint.textScaleX !in 0.1f..10f ||
            !textPaint.textSkewX.isFinite() || textPaint.textSkewX !in -1f..1f ||
            !textPaint.letterSpacing.isFinite() || textPaint.letterSpacing !in 0f..2f
        ) return null
        val card = NativeReviewCard.parse(rawSrc) ?: return null
        return try {
            measure(
                card, rawSrc, width, minOf(maxHeight, MAX_HEIGHT), textPaint, textColor, bgColor,
                template, avatarBitmaps, isNightTheme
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
        isNightTheme: Boolean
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
        val bodyPaint = snapshot(sourcePaint, bodyColor).apply { textSize *= template.bodyTextScale }
        val titlePaint = snapshot(bodyPaint, titleColor).apply {
            isFakeBoldText = true
            textSize *= template.titleTextScale
        }
        val detailPaint = snapshot(bodyPaint, detailColor).apply {
            textSize *= template.detailTextScale
        }
        val linkPaint = snapshot(bodyPaint, themed("#49986f", "#30d158"))
        val likesPaint = snapshot(detailPaint, themed("#666666", "#aeaeb2"))
        val padding = ceil(bodyPaint.textSize * template.paddingEm).toInt()
        val gap = ceil(bodyPaint.textSize * template.gapEm).toInt()
        val contentWidth = width - padding * 2
        if (contentWidth <= 0) return null
        val blocks = ArrayList<TextBlock>()
        val avatars = ArrayList<Avatar>()
        val rules = ArrayList<Float>()
        val decorations = ArrayList<Pair<Path, Paint>>()
        // The reference summary bubble reserves its top 20/1000 width for the upward pointer.
        val pointerHeight = if (card is NativeReviewCard.Review) width * 0.02f else 0f
        var y = padding + pointerHeight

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
            y += rowHeight + gap
            require(y - gap + padding <= maxHeight)
        }

        fun addText(text: String, paint: TextPaint = bodyPaint, singleLine: Boolean = false) {
            val content = trimBlankOuterLines(text)
            // Empty metadata is not a paragraph; keep deliberate blank lines inside real content.
            if (content.isBlank()) return
            val layout = layout(content, paint, contentWidth, singleLine)
            blocks.add(TextBlock(layout, padding.toFloat(), y))
            y += layout.height + gap
            require(y - gap + padding <= maxHeight)
        }

        fun addHeader(name: String, label: String, avatarUrl: String = "") {
            val available = contentWidth - if (author) ceil(width * 0.24f).toInt() else 0
            if (!template.showAvatar) {
                require(available > 0)
                val title = layout(label, titlePaint, available, false)
                blocks.add(TextBlock(title, padding.toFloat(), y))
                y += title.height + gap
                require(y - gap + padding <= maxHeight)
                return
            }
            val diameter = ceil(bodyPaint.textSize * 2f).toInt()
            val headerWidth = available - diameter - gap
            require(headerWidth > 0)
            val layout = layout(label, titlePaint, headerWidth, false)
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
            y += rowHeight + gap
            require(y - gap + padding <= maxHeight)
        }

        fun divider() {
            rules.add(y)
            y += gap
        }

        when (card) {
            is NativeReviewCard.Review -> {
                val god = card.kind == "godReview"
                val labelPaint = snapshot(titlePaint, Color.WHITE)
                val label = if (god) template.godReviewTitle else template.authorReviewTitle
                val inset = ceil(bodyPaint.textSize * 0.3f).toInt()
                val labelWidth = ceil(labelPaint.measureText(label)).toInt().coerceAtLeast(1)
                val labelLayout = layout(label, labelPaint, labelWidth, false)
                val labelBoxWidth = labelWidth + inset * 2
                val textWidth = contentWidth - labelBoxWidth - gap
                require(textWidth > 0)
                val textLayout = layout(card.text, bodyPaint, textWidth, god)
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
                y += rowHeight + gap
                require(y - gap + padding <= maxHeight)
            }
            is NativeReviewCard.AuthorSay -> {
                addHeader(card.authorName, NativeReviewCardTemplate.format(
                    template.authorSayTitle, mapOf("authorName" to card.authorName)), card.avatarUrl)
                addText(card.text)
                if (card.groups.isNotEmpty()) addText("欢迎加入本作品书友群")
                card.groups.forEach { group ->
                    addText(group.name + if (group.tips.isEmpty()) "" else "(${group.tips})")
                    if (group.number.isNotEmpty()) addText(NativeReviewCardTemplate.format(
                        template.groupNumber, mapOf("number" to group.number)), linkPaint)
                }
                if (card.replyCount > 0) addText(NativeReviewCardTemplate.format(
                    template.replyCount, mapOf("replyCount" to card.replyCount.toString())), detailPaint)
                val footer = trimBlankOuterLines(card.footer)
                if (footer.isNotBlank()) addText(
                    (if (card.authorName.isEmpty()) "" else "${card.authorName}：") + footer, detailPaint)
            }
            is NativeReviewCard.ChapterSay -> {
                val total = if (card.totalCount > 9_999) "9999+" else card.totalCount.toString()
                addPair(NativeReviewCardTemplate.format(template.chapterSayTitle,
                    mapOf("totalCount" to card.totalCount.toString())), "${total}条评论 ❯", titlePaint, detailPaint)
                card.reviews.forEachIndexed { index, review ->
                    if (index > 0) divider()
                    addHeader(review.userName, review.userName, review.avatarUrl)
                    addText(review.text)
                    val date = displayTime(review.createTime)
                    val details = if (date.isEmpty()) template.reviewDetailsNoTime else template.reviewDetails
                    val defaults = NativeReviewCardTemplate.Config()
                    val defaultDetails = if (date.isEmpty()) defaults.reviewDetailsNoTime else defaults.reviewDetails
                    val count = review.agreeAmount.toString()
                    if (details == defaultDetails) {
                        addPair(date, count, detailPaint, likesPaint, thumb = true)
                    } else {
                        // Custom template labels remain literal and complete, including their placeholders.
                        addText(NativeReviewCardTemplate.format(details,
                            mapOf("time" to date, "agreeAmount" to count)), detailPaint)
                    }
                }
            }
        }
        if (author) {
            val w = width.toFloat()
            val ribbon = Path().apply {
                moveTo(w * 0.767528f, 0f)
                // The card's shared corner clip defines the outer edge; a second curve leaves a wedge.
                lineTo(w, 0f)
                lineTo(w, w * 0.057683f)
                lineTo(w * 0.815652f, w * 0.057827f)
                cubicTo(w * 0.775814f, w * 0.046159f, w * 0.786328f, w * 0.016096f,
                    w * 0.767528f, 0f)
                close()
            }
            decorations.add(ribbon to Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(w * 0.767528f, 0f, w, w * 0.057827f,
                    Color.rgb(139, 171, 245), Color.rgb(104, 133, 218), Shader.TileMode.CLAMP)
            })
            val ribbonPaint = snapshot(titlePaint, Color.WHITE).apply { textSize *= 0.8f }
            val ribbonWidth = ceil(w * 0.20f).toInt().coerceAtLeast(1)
            val metrics = ribbonPaint.fontMetrics
            // 缎带按卡片宽度定高；放大正文时仍须完整保留这三个固定标签字。
            ribbonPaint.textSize *= minOf(
                1f,
                ribbonWidth / ribbonPaint.measureText("作家说").coerceAtLeast(1f),
                w * 0.057827f / (metrics.bottom - metrics.top).coerceAtLeast(1f),
            ) * 0.95f
            val ribbonText = layout("作家说", ribbonPaint, ribbonWidth, false)
            require(ribbonText.lineCount == 1)
            blocks.add(TextBlock(ribbonText, w * 0.80f + (ribbonWidth - ribbonPaint.measureText("作家说")) / 2f,
                max(0f, (w * 0.057827f - ribbonText.height) / 2f)))
        }
        val height = ceil(y - gap + padding).toInt()
        if (height !in 1..maxHeight || width.toLong() * height > MAX_PIXELS) return null
        val size = Size(width, height)
        val surfaceColor = themed(if (styled) "#e6ecda" else "#eaeede", "#2c2c2e")
        val surfacePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = surfaceColor }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (styled) mix(surfaceColor, titleColor, 0.10f) else surfaceColor
            style = Paint.Style.STROKE
            strokeWidth = 1f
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
            rules.forEach { rule ->
                canvas.drawLine(padding.toFloat(), rule, (width - padding).toFloat(), rule, borderPaint)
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

    private fun trimBlankOuterLines(text: String): String {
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
        return if (start == 0 && end == text.length) text else text.substring(start, end)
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

    private fun layout(text: CharSequence, paint: TextPaint, width: Int, singleLine: Boolean): StaticLayout {
        val content = if (singleLine) {
            TextUtils.ellipsize(text.toString().replace('\n', ' ').replace('\r', ' '), paint, width.toFloat(), TextUtils.TruncateAt.END)
        } else text
        val result = StaticLayout.Builder.obtain(content, 0, content.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(true)
            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
            .build()
        require(result.lineCount > 0 && result.getLineEnd(result.lineCount - 1) == content.length)
        if (singleLine) require(result.lineCount == 1)
        // Unbreakable glyphs and skewed/negative-advance paints can overrun narrow card bounds.
        for (line in 0 until result.lineCount) {
            require(result.getLineLeft(line) >= 0f && result.getLineRight(line) <= width + 0.5f)
        }
        return result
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
