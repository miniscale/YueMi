package io.legado.app.ui.config.review

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint
import android.util.AttributeSet
import android.view.View
import com.google.gson.JsonObject
import io.legado.app.help.config.NativeReviewCardDrafts
import io.legado.app.model.NativeReviewCardRenderer
import okio.ByteString.Companion.encodeUtf8

/** 本地固定示例直接复用正文 Renderer；没有 URL、头像下载或书源执行。 */
class NativeReviewCardPreviewView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {
    private var draft: NativeReviewCardDrafts.Draft? = null
    private var prepared: NativeReviewCardRenderer.Prepared? = null
    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val destination = RectF()
    private var preparedWidth = -1
    private var previewNight = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    private var chapterHasReviews = true

    /** 仅改变本地示例的布局和配色，不写入草稿或应用主题。 */
    fun setPreviewMode(night: Boolean, chapterHasReviews: Boolean) {
        if (previewNight == night && this.chapterHasReviews == chapterHasReviews) return
        previewNight = night
        this.chapterHasReviews = chapterHasReviews
        preparedWidth = -1
        requestLayout()
        invalidate()
    }

    fun setDraft(value: NativeReviewCardDrafts.Draft) {
        if (draft == value) return
        draft = value
        preparedWidth = -1
        contentDescription = "离线示例预览：${typeLabel(value.selectedType)}。${if (value.selectedType in value.value.showTypes) "正文中显示" else "正文中隐藏，预览仅供编辑"}"
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(1)
        val value = draft
        if (preparedWidth != width && value != null) {
            preparedWidth = width
            val textColor = if (previewNight) Color.LTGRAY else Color.DKGRAY
            val background = if (previewNight) Color.BLACK else Color.WHITE
            paint.textSize = value.value.legacyTextSize * resources.displayMetrics.scaledDensity
            paint.color = textColor
            prepared = NativeReviewCardRenderer.prepare(
                rawSrc = if (value.selectedType == "chapterSay" && !chapterHasReviews) emptyChapterSample else samples.getValue(value.selectedType),
                width = width,
                maxHeight = 16_384,
                textPaint = paint,
                textColor = textColor,
                bgColor = background,
                template = value.value.template,
                isNightTheme = previewNight,
                typography = value.value.typography,
                scaledDensity = resources.displayMetrics.scaledDensity,
                density = resources.displayMetrics.density,
            )
        }
        val desired = prepared?.size?.height ?: (80 * resources.displayMetrics.density).toInt()
        setMeasuredDimension(width, resolveSize(desired, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        // Keep the area outside the card transparent so the settings surface shows through.
        val plan = prepared
        if (plan != null) {
            destination.set(0f, 0f, width.toFloat(), plan.size.height.toFloat())
            plan.drawTo(canvas, destination, true)
        } else {
            paint.textSize = 14 * resources.displayMetrics.scaledDensity
            canvas.drawText("当前版面无法完整容纳示例，请调整参数", 0f, -paint.fontMetrics.ascent, paint)
        }
    }

    private companion object {
        val emptyChapterSample = "native://review," + JsonObject().apply {
            addProperty("nativeCard", """{"v":1,"kind":"chapterSay","totalCount":12,"reviews":[]}""".encodeUtf8().base64())
        }
        val samples = mapOf(
            "godReview" to """{"v":1,"kind":"godReview","text":"示例神评论，独立字号与行距。","paragraphId":"preview"}""",
            "authorReview" to """{"v":1,"kind":"authorReview","text":"示例作家评论，保留原卡片布局。\n第二段用于查看独立段距。","paragraphId":"preview"}""",
            "authorSay" to """{"v":1,"kind":"authorSay","authorName":"示例作者","avatarUrl":"","text":"这是一段离线示例正文。\n这是第二段，调整段距可直接查看变化。","groups":[{"name":"示例读者群","tips":"示例群提示","number":"123456","actionUrl":""}],"replyCount":8,"footer":"示例底部提示"}""",
            "chapterSay" to """{"v":1,"kind":"chapterSay","totalCount":12,"reviews":[{"userName":"示例读者","text":"示例本章说正文，展示行距。\n第二段用于查看独立段距。","createTime":"示例时间","agreeAmount":3,"avatarUrl":""}]}""",
        ).mapValues { (_, json) ->
            "native://review," + JsonObject().apply { addProperty("nativeCard", json.encodeUtf8().base64()) }
        }
    }
}
