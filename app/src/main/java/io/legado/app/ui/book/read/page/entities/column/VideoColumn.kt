package io.legado.app.ui.book.read.page.entities.column

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.annotation.Keep
import io.legado.app.model.ImageProvider
import io.legado.app.model.ReadBook
import io.legado.app.model.ReaderVideo
import io.legado.app.ui.book.read.page.ContentTextView
import io.legado.app.ui.book.read.page.entities.TextLine
import io.legado.app.ui.book.read.page.entities.TextLine.Companion.emptyTextLine
import io.legado.app.utils.dpToPx

/** 正文视频的静态占位列；解码和控制条由阅读页的真实子视图负责。 */
@Keep
class VideoColumn(
    override var start: Float,
    override var end: Float,
    val video: ReaderVideo,
    val baseUrl: String,
    val key: String,
) : BaseColumn {
    override var textLine: TextLine = emptyTextLine
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var playbackActive = false

    /** 真实播放器接管显示时隐藏静态预览，并同时失效行与页缓存，避免留出黑框或旧封面。 */
    fun setPlaybackActive(active: Boolean) {
        if (playbackActive == active) return
        playbackActive = active
        textLine.invalidateSelf()
        textLine.textPage.invalidate()
    }

    override fun draw(view: ContentTextView, canvas: Canvas) {
        if (playbackActive) return
        val height = textLine.height
        val bounds = RectF(start, 0f, end, height)
        paint.color = Color.BLACK
        canvas.drawRect(bounds, paint)
        val book = ReadBook.book
        val poster = video.poster
        if (book != null && !poster.isNullOrBlank()) {
            val bitmap = ImageProvider.getImage(book, poster, (end - start).toInt(), height.toInt())
            val scale = minOf((end - start) / bitmap.width, height / bitmap.height)
            val width = bitmap.width * scale
            val imageHeight = bitmap.height * scale
            val left = start + (end - start - width) / 2f
            val top = (height - imageHeight) / 2f
            canvas.drawBitmap(bitmap, null, RectF(left, top, left + width, top + imageHeight), view.imagePaint)
        }
        val centerX = (start + end) / 2f
        val centerY = height / 2f
        val radius = minOf(26.dpToPx().toFloat(), height / 4f)
        paint.color = 0xAA000000.toInt()
        canvas.drawCircle(centerX, centerY, radius, paint)
        paint.color = Color.WHITE
        val triangle = Path().apply {
            moveTo(centerX - radius * .25f, centerY - radius * .45f)
            lineTo(centerX + radius * .5f, centerY)
            lineTo(centerX - radius * .25f, centerY + radius * .45f)
            close()
        }
        canvas.drawPath(triangle, paint)
    }

    override fun isTouch(x: Float): Boolean = x >= start && x <= end
}
