package io.legado.app.ui.widget.components.image

import android.content.Context
import android.graphics.Matrix
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.widget.FrameLayout
import android.widget.ImageView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.request.transition.Transition
import io.legado.app.ui.widget.image.PhotoView
import java.io.File

/** Bounded animated images keep Glide animation and the existing PhotoView's native gestures. */
internal class AppAnimatedImageView(
    context: Context,
    private val file: File,
    private val onError: () -> Unit,
) : FrameLayout(context) {
    private val photo = PhotoView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setMaxScale(4f)
        setMinScale(0.5f)
    }
    private val requests = Glide.with(context)
    private var target: CustomTarget<Drawable>? = null
    private var released = false
    var onOutsideImageClick: (() -> Unit)? = null

    init {
        addView(photo, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        photo.setOnSingleTapConfirmedListener { x, y ->
            if (!released) {
                val drawable = photo.drawable
                val inverse = Matrix()
                if (drawable != null && photo.getDisplayMatrixCopy().invert(inverse)) {
                    val source = floatArrayOf(x - photo.paddingLeft, y - photo.paddingTop)
                    inverse.mapPoints(source)
                    if (paragraphImageIsOutside(
                            source[0], source[1], drawable.intrinsicWidth, drawable.intrinsicHeight,
                        )
                    ) {
                        onOutsideImageClick?.invoke()
                    }
                }
            }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (released || target != null || w <= 0 || h <= 0) return
        val targetWidth = w.coerceAtMost(2048)
        val targetHeight = h.coerceAtMost(2048)
        val imageTarget = object : CustomTarget<Drawable>(targetWidth, targetHeight) {
            override fun onResourceReady(resource: Drawable, transition: Transition<in Drawable>?) {
                if (released) return
                photo.setImageDrawable(resource)
                startAnimation()
            }

            override fun onLoadFailed(errorDrawable: Drawable?) {
                if (!released) onError()
            }

            override fun onLoadCleared(placeholder: Drawable?) {
                photo.resetZoom()
                stopAnimation()
                photo.setImageDrawable(null)
            }

            override fun onStart() { startAnimation() }
            override fun onStop() { stopAnimation() }
        }
        target = imageTarget
        requests.load(file).override(targetWidth, targetHeight).fitCenter()
            .diskCacheStrategy(DiskCacheStrategy.NONE).skipMemoryCache(true).into(imageTarget)
    }

    /** Enlarge using PhotoView's existing animation, minimum/maximum and centering rules. */
    fun zoomIn() {
        if (isImageReady()) photo.setScale(photo.getScale() * 1.5f)
    }

    /** Reduce using PhotoView's native bounds; an unloaded or released image is ignored. */
    fun zoomOut() {
        if (isImageReady()) photo.setScale(photo.getScale() / 1.5f)
    }

    /** One decoded Drawable pixel per screen pixel; Glide may downsample the animated source. */
    fun actualSize() {
        if (!isImageReady()) return
        val drawable = photo.drawable ?: return
        val scale = paragraphDrawableActualSizeScale(
            drawable.intrinsicWidth, photo.getInfo().mBaseRect.width(),
        ) ?: return
        // Keep the usual fourfold maximum, but always permit the decoded image's actual size.
        photo.setMaxScale(maxOf(4f, scale))
        photo.setScale(scale)
    }

    /** Restore PhotoView's initial centered fit while keeping the animation resource alive. */
    fun resetZoom() {
        if (isImageReady()) photo.resetZoom()
    }

    private fun isImageReady(): Boolean =
        !released && photo.drawable != null && photo.width > 0 && photo.height > 0

    private fun startAnimation() {
        if (released) return
        photo.drawable?.setVisible(true, true)
        (photo.drawable as? Animatable)?.start()
    }

    private fun stopAnimation() {
        (photo.drawable as? Animatable)?.stop()
        photo.drawable?.setVisible(false, false)
    }

    fun releaseImage() {
        if (released) return
        released = true
        onOutsideImageClick = null
        photo.setOnSingleTapConfirmedListener(null)
        photo.resetZoom()
        stopAnimation()
        target?.let { requests.clear(it) }
        target = null
        photo.setImageDrawable(null)
    }
}
