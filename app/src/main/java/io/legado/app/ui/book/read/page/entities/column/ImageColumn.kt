package io.legado.app.ui.book.read.page.entities.column

import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import androidx.annotation.Keep
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import io.legado.app.help.config.AppConfig
import io.legado.app.model.ImageProvider
import io.legado.app.model.NativeReviewCardRenderer
import io.legado.app.model.ReadBook
import io.legado.app.ui.book.read.page.ContentTextView
import io.legado.app.ui.book.read.page.entities.TextLine
import io.legado.app.ui.book.read.page.entities.TextLine.Companion.emptyTextLine
import io.legado.app.utils.dpToPx
import io.legado.app.utils.toastOnUi
import splitties.init.appCtx
import java.lang.ref.WeakReference

/**
 * 图片列
 */
@Keep
data class ImageColumn(
    override var start: Float,
    override var end: Float,
    var src: String,
    var click: String? = null,
    var isAnimated: Boolean = false,
    val nativeCard: NativeReviewCardRenderer.Prepared? = null,
) : BaseColumn {

    override var textLine: TextLine = emptyTextLine
    private var attachedViewRef: WeakReference<ContentTextView>? = null
    private val animatedImage by lazy {
        AnimatedImageBinding<ContentTextView, ImageProvider.GifResource>(
            onAttach = { view, resource ->
                attachedViewRef = WeakReference(view)
                resource.drawable.let { drawable ->
                    drawable.callback = drawableCallback
                    if (!drawable.isRunning) drawable.start()
                }
            },
            onDetach = { resource ->
                resource.drawable.let { drawable ->
                    drawable.stop()
                    if (drawable.callback === drawableCallback) drawable.callback = null
                }
                attachedViewRef?.clear()
                attachedViewRef = null
            },
            onRelease = { resource -> resource.close() },
            onReady = { view ->
                textLine.invalidateSelf()
                view.postInvalidateOnAnimation()
            },
        )
    }
    private val drawableCallback = object : Drawable.Callback {
        override fun invalidateDrawable(who: Drawable) {
            textLine.invalidateSelf()
            attachedViewRef?.get()?.postInvalidateOnAnimation()
        }

        override fun scheduleDrawable(who: Drawable, what: Runnable, `when`: Long) {
            val view = attachedViewRef?.get() ?: return
            val delay = (`when` - android.os.SystemClock.uptimeMillis()).coerceAtLeast(0L)
            view.postDelayed(what, delay)
        }

        override fun unscheduleDrawable(who: Drawable, what: Runnable) {
            attachedViewRef?.get()?.removeCallbacks(what)
        }
    }

    override fun draw(view: ContentTextView, canvas: Canvas) {
        val book = ReadBook.book ?: return

        val height = textLine.height
        val width = (end - start).toInt().coerceAtLeast(1)
        // 块图的边界由排版决定；先拒绝离屏行，避免滚动时反复解码或重建整卡位图。
        if (textLine.isImage) {
            @Suppress("DEPRECATION") // API 23 可用的重载。
            val clippedOut = canvas.quickReject(start, 0f, end, height, Canvas.EdgeType.AA)
            if (clippedOut) return
        }

        val plan = nativeCard
        val imagePaint = view.imagePaint
        // Group alpha/filter/blend effects belong to the finished image. Preserve that bitmap path
        // rather than adding an offscreen layer around each directly drawn card.
        // Without line recording a warm bitmap is cheaper than replaying every layout each frame.
        val directCard = !isAnimated && plan != null && AppConfig.optimizeRender &&
            !textLine.hasAnimatedColumn && imagePaint.alpha == 255 &&
            imagePaint.colorFilter == null && imagePaint.xfermode == null &&
            imagePaint.maskFilter == null && imagePaint.shader == null
        if (directCard) {
            val destination = if (textLine.isImage) {
                RectF(start, 0f, end, height)
            } else {
                val h = (end - start) / plan.size.width * plan.size.height
                val top = (height - h) / 2f
                RectF(start, top, end, top + h)
            }
            @Suppress("DEPRECATION")
            val clippedOut = canvas.quickReject(destination, Canvas.EdgeType.AA)
            if (clippedOut) return
            try {
                if (plan.drawTo(canvas, destination,
                        io.legado.app.model.NativeReviewCard.isNativeSource(src))) return
            } catch (e: Exception) {
                appCtx.toastOnUi(e.localizedMessage)
                return
            }
        }

        val drawable = if (isAnimated) animatedImage.resource?.drawable else null
        val bitmap = if (isAnimated && drawable != null) {
            null
        } else {
            nativeCard?.takeUnless { directCard }?.let { plan ->
                if (io.legado.app.model.NativeReviewCard.isNativeSource(src)) {
                    ImageProvider.getNativeCardWithPlaceholder(plan)
                } else {
                    ImageProvider.getNativeCard(plan)
                }
            } ?: ImageProvider.getImage(
                book,
                src,
                width,
                height.toInt()
            )
        }

        val rectF = if (textLine.isImage) {
            RectF(start, 0f, end, height)
        } else {
            /*以宽度为基准保持图片的原始比例叠加，当div为负数时，允许高度比字符更高*/
            val imageWidth = drawable?.intrinsicWidth ?: bitmap!!.width
            val imageHeight = drawable?.intrinsicHeight ?: bitmap!!.height
            val h = (end - start) / imageWidth * imageHeight
            val div = (height - h) / 2
            RectF(start, div, end, height - div)
        }
        if (isAnimated) {
            // 滚动模式仍会遍历屏幕外的行，只有实际绘制区域可见时才保留动画绑定。
            @Suppress("DEPRECATION") // 使用 API 23 可用的重载。
            val clippedOut = canvas.quickReject(rectF, Canvas.EdgeType.AA)
            if (clippedOut) return
            view.registerAnimatedColumn(this)
        }
        kotlin.runCatching {
            if (isAnimated && drawable != null) {
                drawable.bounds = Rect(
                    rectF.left.toInt(),
                    rectF.top.toInt(),
                    rectF.right.toInt(),
                    rectF.bottom.toInt()
                )
                drawable.draw(canvas)
            } else {
                canvas.drawBitmap(bitmap!!, null, rectF, view.imagePaint)
            }
        }.onFailure { e ->
            appCtx.toastOnUi(e.localizedMessage)
        }
    }

    override fun isTouch(x: Float): Boolean {
        return x > start && x < end + 20.dpToPx()
    }

    fun attachAnimatedView(view: ContentTextView) {
        if (!isAnimated || !view.isShown || view.windowVisibility != android.view.View.VISIBLE) return
        val owner = view.findViewTreeLifecycleOwner() ?: return
        val book = ReadBook.book ?: return
        val bookSource = ReadBook.bookSource
        animatedImage.attach(view, owner.lifecycleScope) {
            ImageProvider.getGifDrawable(
                book = book,
                src = src,
                width = (end - start).toInt().coerceAtLeast(1),
                height = textLine.height.toInt().coerceAtLeast(1),
                bookSource = bookSource,
            )
        }
    }

    fun detachAnimatedView(view: ContentTextView) {
        if (!isAnimated) return
        animatedImage.detach(view)
    }

}
