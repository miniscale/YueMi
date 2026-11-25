package io.legado.app.model

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.Size
import okio.ByteString.Companion.encodeUtf8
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
 * 裁切或省略。只有原 SVG 就是摘要的神评允许单行省略。头像首版使用固定初字占位，
 * 不加载网络资源；点击和导出仍由原始 SVG URL 负责。Prepared 不持有位图，可在 LRU
 * 驱逐后重新绘制，也不会在测量阶段分配位图。
 */
object NativeReviewCardRenderer {
    private const val MAX_WIDTH = 8_192
    private const val MAX_HEIGHT = 32_768
    private const val MAX_PIXELS = 8_388_608L
    private const val RENDER_VERSION = "native-review-card/1"

    /** Measured draw plan. Its paint/layout snapshots are independent of subsequent reader changes. */
    class Prepared internal constructor(
        val size: Size,
        val cacheKey: String,
        private val draw: (Canvas) -> Unit
    ) {
        /** Creates a fresh exact-size bitmap; allocation/drawing failures preserve the SVG fallback. */
        @Synchronized
        fun render(): Bitmap? {
            var bitmap: Bitmap? = null
            return try {
                Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888).also {
                    bitmap = it
                    draw(Canvas(it))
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
     */
    fun prepare(
        rawSrc: String,
        width: Int,
        maxHeight: Int,
        textPaint: TextPaint,
        textColor: Int,
        bgColor: Int
    ): Prepared? {
        if (width !in 1..MAX_WIDTH || maxHeight <= 0 ||
            !textPaint.textSize.isFinite() || textPaint.textSize !in 1f..512f ||
            !textPaint.textScaleX.isFinite() || textPaint.textScaleX !in 0.1f..10f ||
            !textPaint.textSkewX.isFinite() || textPaint.textSkewX !in -1f..1f ||
            !textPaint.letterSpacing.isFinite() || textPaint.letterSpacing !in 0f..2f
        ) return null
        val card = NativeReviewCard.parse(rawSrc) ?: return null
        return try {
            measure(card, rawSrc, width, minOf(maxHeight, MAX_HEIGHT), textPaint, textColor, bgColor)
        } catch (_: Exception) {
            null
        }
    }

    private data class TextBlock(val layout: StaticLayout, val x: Float, val y: Float)
    private data class Avatar(val initial: String, val centerX: Float, val centerY: Float, val radius: Float)

    private fun measure(
        card: NativeReviewCard.Card,
        rawSrc: String,
        width: Int,
        maxHeight: Int,
        sourcePaint: TextPaint,
        textColor: Int,
        bgColor: Int
    ): Prepared? {
        val bodyPaint = snapshot(sourcePaint, textColor)
        val titlePaint = snapshot(bodyPaint, textColor).apply { isFakeBoldText = true }
        val detailPaint = snapshot(bodyPaint, mix(bgColor, textColor, 0.72f)).apply { textSize *= 0.85f }
        val padding = ceil(bodyPaint.textSize * 0.75f).toInt()
        val gap = ceil(bodyPaint.textSize * 0.55f).toInt()
        val contentWidth = width - padding * 2
        if (contentWidth <= 0) return null
        val blocks = ArrayList<TextBlock>()
        val avatars = ArrayList<Avatar>()
        val rules = ArrayList<Float>()
        var y = padding.toFloat()

        fun addText(text: String, paint: TextPaint = bodyPaint, singleLine: Boolean = false) {
            val layout = layout(text, paint, contentWidth, singleLine)
            blocks.add(TextBlock(layout, padding.toFloat(), y))
            y += layout.height + gap
            require(y <= maxHeight)
        }

        fun addHeader(name: String, label: String) {
            val diameter = ceil(bodyPaint.textSize * 2f).toInt()
            val headerWidth = contentWidth - diameter - gap
            require(headerWidth > 0)
            val layout = layout(label, titlePaint, headerWidth, false)
            val rowHeight = max(diameter, layout.height)
            val initial = if (name.isEmpty()) "评" else name.substring(0, name.offsetByCodePoints(0, 1))
            avatars.add(Avatar(initial, padding + diameter / 2f, y + rowHeight / 2f, diameter / 2f))
            blocks.add(TextBlock(layout, (padding + diameter + gap).toFloat(), y + (rowHeight - layout.height) / 2f))
            y += rowHeight + gap
            require(y <= maxHeight)
        }

        fun divider() {
            rules.add(y)
            y += gap
        }

        when (card) {
            is NativeReviewCard.Review -> {
                addText(if (card.kind == "godReview") "神评" else "作家评论", titlePaint)
                addText(card.text, singleLine = card.kind == "godReview")
            }
            is NativeReviewCard.AuthorSay -> {
                addHeader(card.authorName, "作家说 · ${card.authorName}")
                addText(card.text)
                card.groups.forEach { group ->
                    divider()
                    addText(group.name, titlePaint)
                    if (group.tips.isNotEmpty()) addText(group.tips)
                    if (group.number.isNotEmpty()) addText("群号：${group.number}", detailPaint)
                }
                divider()
                addText("${card.replyCount} 条回复", detailPaint)
                if (card.footer.isNotEmpty()) addText(card.footer, detailPaint)
            }
            is NativeReviewCard.ChapterSay -> {
                addText("本章说 · ${card.totalCount}", titlePaint)
                card.reviews.forEachIndexed { index, review ->
                    if (index > 0) divider()
                    addHeader(review.userName, review.userName)
                    addText(review.text)
                    val date = displayTime(review.createTime)
                    val details = if (date.isEmpty()) {
                        "赞 ${review.agreeAmount}"
                    } else {
                        "$date · 赞 ${review.agreeAmount}"
                    }
                    addText(details, detailPaint)
                }
            }
        }
        val height = ceil(y - gap + padding).toInt()
        if (height !in 1..maxHeight || width.toLong() * height > MAX_PIXELS) return null
        val size = Size(width, height)
        val surfacePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = mix(bgColor, textColor, 0.05f) }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = mix(bgColor, textColor, 0.16f)
            style = Paint.Style.STROKE
            strokeWidth = 1f
        }
        val avatarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = mix(bgColor, textColor, 0.13f) }
        val initialPaint = snapshot(bodyPaint, textColor).apply { textAlign = Paint.Align.CENTER }
        val radius = bodyPaint.textSize * 0.5f
        val bounds = RectF(0.5f, 0.5f, width - 0.5f, height - 0.5f)
        val key = buildString {
            append(RENDER_VERSION).append('|').append(rawSrc.encodeUtf8().sha256().hex())
            append('|').append(width).append('x').append(height)
            append('|').append(textColor).append('|').append(bgColor)
            append('|').append(System.identityHashCode(bodyPaint.typeface))
            append('|').append(bodyPaint.textSize).append('|').append(bodyPaint.textScaleX)
            append('|').append(bodyPaint.textSkewX).append('|').append(bodyPaint.letterSpacing)
            append('|').append(bodyPaint.flags).append('|').append(bodyPaint.fontFeatureSettings)
            append('|').append(bodyPaint.textLocale.toLanguageTag())
            append('|').append(bodyPaint.isElegantTextHeight).append('|').append(bodyPaint.hinting)
            // Formatted dates depend on the current year/timezone, not only the source payload.
            blocks.forEach { append('|').append(it.layout.text.toString().encodeUtf8().sha256().hex()) }
        }.encodeUtf8().sha256().hex()
        return Prepared(size, "$RENDER_VERSION:$key") { canvas ->
            canvas.drawRoundRect(bounds, radius, radius, surfacePaint)
            canvas.drawRoundRect(bounds, radius, radius, borderPaint)
            rules.forEach { rule ->
                canvas.drawLine(padding.toFloat(), rule, (width - padding).toFloat(), rule, borderPaint)
            }
            avatars.forEach { avatar ->
                canvas.drawCircle(avatar.centerX, avatar.centerY, avatar.radius, avatarPaint)
                val metrics = initialPaint.fontMetrics
                val baseline = avatar.centerY - (metrics.ascent + metrics.descent) / 2f
                canvas.drawText(avatar.initial, avatar.centerX, baseline, initialPaint)
            }
            blocks.forEach { block ->
                val saved = canvas.save()
                canvas.translate(block.x, block.y)
                block.layout.draw(canvas)
                canvas.restoreToCount(saved)
            }
        }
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

    private fun layout(text: String, paint: TextPaint, width: Int, singleLine: Boolean): StaticLayout {
        val content = if (singleLine) {
            TextUtils.ellipsize(text.replace('\n', ' ').replace('\r', ' '), paint, width.toFloat(), TextUtils.TruncateAt.END)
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
