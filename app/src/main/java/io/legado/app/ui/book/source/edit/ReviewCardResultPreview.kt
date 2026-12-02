package io.legado.app.ui.book.source.edit

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.View
import io.legado.app.help.config.NativeReviewCardSettings
import io.legado.app.model.NativeReviewCard
import io.legado.app.model.NativeReviewCardRenderer

/** Actual test result rendered by the reader engine, without avatar/network or a card-sized bitmap. */
class ReviewCardResultPreview(context: Context) : View(context) {
    private var source = ""
    private var settings: NativeReviewCardSettings.Snapshot? = null
    private var prepared: NativeReviewCardRenderer.Prepared? = null
    private var fallback: StaticLayout? = null
    private var preparedWidth = -1
    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val destination = RectF()

    fun setCard(raw: String, style: NativeReviewCardSettings.Snapshot) {
        source = raw
        settings = style
        preparedWidth = -1
        contentDescription = NativeReviewCard.parse(raw)?.let(NativeReviewCard::fallbackText).orEmpty()
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(1)
        val style = settings
        if (width != preparedWidth && style != null) {
            preparedWidth = width
            val text = io.legado.app.lib.theme.ThemeUtils.resolveColor(
                context, android.R.attr.textColorPrimary, Color.DKGRAY
            )
            val background = io.legado.app.lib.theme.ThemeUtils.resolveColor(
                context, android.R.attr.colorBackground, Color.WHITE
            )
            paint.textSize = style.legacyTextSize * resources.displayMetrics.scaledDensity
            paint.color = text
            prepared = NativeReviewCardRenderer.prepare(source, width, 16_384, paint, text, background,
                template = style.template, typography = style.typography,
                scaledDensity = resources.displayMetrics.scaledDensity,
                density = resources.displayMetrics.density,
                isNightTheme = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)
            fallback = if (prepared == null) StaticLayout.Builder.obtain(contentDescription, 0,
                contentDescription.length, paint, width).setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(true).build() else null
        }
        setMeasuredDimension(width, resolveSize(prepared?.size?.height ?: fallback?.height ?: 1, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val plan = prepared
        if (plan != null) {
            destination.set(0f, 0f, width.toFloat(), plan.size.height.toFloat())
            plan.drawTo(canvas, destination, true)
        } else fallback?.draw(canvas)
    }
}
