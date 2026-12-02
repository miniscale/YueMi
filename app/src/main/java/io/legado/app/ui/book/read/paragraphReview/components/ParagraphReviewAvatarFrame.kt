package io.legado.app.ui.book.read.paragraphReview.components

import android.content.Context
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.view.View
import android.widget.ImageView
import androidx.appcompat.widget.AppCompatImageView
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.bumptech.glide.Glide
import com.bumptech.glide.RequestManager
import com.bumptech.glide.load.Option
import com.bumptech.glide.request.RequestOptions
import com.bumptech.glide.request.target.DrawableImageViewTarget
import com.bumptech.glide.request.transition.Transition
import io.legado.app.help.config.AppConfig
import io.legado.app.help.glide.ImageLoader

/** Each list row can supply a derived state combining scroll idleness and key visibility. */
internal val LocalParagraphReviewFrameMotion = compositionLocalOf<State<Boolean>?> { null }

/** Native Drawable rendering is deliberately limited to the decorative avatar frame. */
@Composable
internal fun ParagraphReviewAvatarFrame(
    modifier: Modifier = Modifier,
    model: String,
    size: Dp,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val sizePx = with(LocalDensity.current) { size.roundToPx().coerceAtLeast(1) }
    val rowMotion = LocalParagraphReviewFrameMotion.current
    // Compose 1.12 exposes the observed system scale in the effect context, not a Local.
    val motionScale = rememberCoroutineScope().coroutineContext[MotionDurationScale]
    AndroidView(
        modifier = modifier.size(size),
        factory = { ParagraphReviewFrameView(it) },
        onReset = { it.reset() },
        onRelease = { it.reset() },
        update = { view ->
            view.bind(
                model = model,
                sizePx = sizePx,
                lifecycle = lifecycle,
                loadAllowed = rowMotion?.value ?: true,
                animationAllowed = (rowMotion?.value ?: true) && !AppConfig.isEInkMode &&
                    (motionScale?.scaleFactor ?: 1f) >= FRAME_MOTION_MIN_SCALE,
            )
        },
    )
}

private const val FRAME_MOTION_MIN_SCALE = 0.5f
private val FRAME_DRAWABLE_INSTANCE = Option.memory<Any>(
    "io.legado.app.ui.book.read.paragraphReview.components.ParagraphReviewAvatarFrame.drawableInstance",
)

/**
 * Optional fitting preserves platform animated Drawables that cannot become Bitmaps. The
 * memory-only key isolates mutable animation/callback state between Views without changing
 * disk cache keys; the token must not retain a View or its Context.
 */
internal fun paragraphReviewFrameRequestOptions(sizePx: Int, instanceKey: Any): RequestOptions =
    RequestOptions()
        .override(sizePx, sizePx)
        .optionalFitCenter()
        .set(FRAME_DRAWABLE_INSTANCE, instanceKey)

/** Retains request identity while a new decorative frame waits for an idle, visible row. */
internal class ParagraphReviewFrameRequestState {
    private var model: String? = null
    private var sizePx = 0
    private var pending = false

    fun update(model: String, sizePx: Int): Boolean {
        if (this.model == model && this.sizePx == sizePx) return false
        this.model = model
        this.sizePx = sizePx
        pending = true
        return true
    }

    fun takePendingRequest(loadAllowed: Boolean): Boolean {
        if (!pending || !loadAllowed) return false
        pending = false
        return true
    }

    fun reset() {
        model = null
        sizePx = 0
        pending = false
    }
}

/**
 * Reapplies our gate after Glide's automatic Animatable.start calls. Stopping leaves the
 * Drawable installed and visible, so scrolling and backgrounding retain the current frame.
 */
internal class ParagraphReviewFrameTarget(view: ImageView) : DrawableImageViewTarget(view) {
    private var resource: Drawable? = null
    private var playbackAllowed = false

    fun setPlaybackAllowed(allowed: Boolean) {
        playbackAllowed = allowed
        applyPlayback()
    }

    override fun onResourceReady(resource: Drawable, transition: Transition<in Drawable>?) {
        this.resource = resource
        super.onResourceReady(resource, transition)
        // setResource alone is too early: ImageViewTarget starts animations afterwards.
        applyPlayback()
    }

    override fun onStart() {
        super.onStart()
        applyPlayback()
    }

    override fun onLoadCleared(placeholder: Drawable?) {
        super.onLoadCleared(placeholder)
        resource = null
    }

    override fun onLoadStarted(placeholder: Drawable?) {
        resource = null
        super.onLoadStarted(placeholder)
    }

    override fun onLoadFailed(errorDrawable: Drawable?) {
        resource = null
        super.onLoadFailed(errorDrawable)
    }

    private fun applyPlayback() {
        val drawable = resource ?: return
        val animation = drawable as? Animatable ?: return
        if (playbackAllowed) {
            if (!animation.isRunning) {
                drawable.setVisible(true, false)
                animation.start()
            }
        } else {
            animation.stop()
        }
    }
}

/** Owns only this frame's request and removes its lifecycle observer on reset/release. */
private class ParagraphReviewFrameView(context: Context) : AppCompatImageView(context) {
    private val target = ParagraphReviewFrameTarget(this)
    private val requestState = ParagraphReviewFrameRequestState()
    private val drawableInstanceKey = Any()
    private var requestManager: RequestManager? = null
    private var lifecycle: Lifecycle? = null
    private var animationAllowed = false
    private var requestPaused = false
    private val lifecycleObserver = LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_DESTROY) reset() else updateActivity()
    }

    init {
        scaleType = ScaleType.FIT_CENTER
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun bind(
        model: String,
        sizePx: Int,
        lifecycle: Lifecycle,
        loadAllowed: Boolean,
        animationAllowed: Boolean,
    ) {
        this.animationAllowed = animationAllowed
        val requestChanged = requestState.update(model, sizePx)
        if (requestChanged) {
            requestPaused = false
            requestManager?.clear(target)
        }
        if (this.lifecycle !== lifecycle) {
            this.lifecycle?.removeObserver(lifecycleObserver)
            this.lifecycle = lifecycle
            lifecycle.addObserver(lifecycleObserver)
        }
        if (lifecycle.currentState == Lifecycle.State.DESTROYED) {
            reset()
            return
        }
        updateActivity()
        // Playback preferences (e-ink/reduced motion) must still permit a static frame.
        // Scrolling only defers new requests; an already decoded frame stays installed.
        if (requestState.takePendingRequest(loadAllowed)) {
            requestPaused = false
            // This View owns the application-scoped request so its explicit lifecycle and
            // playback gates retain completed frames and cancel only inactive in-flight work.
            val imageContext = context.applicationContext
            requestManager = Glide.with(imageContext)
            ImageLoader.load(imageContext, model)
                .apply(paragraphReviewFrameRequestOptions(sizePx, drawableInstanceKey))
                .into(target)
            updateActivity()
        }
    }

    fun reset() {
        animationAllowed = false
        target.setPlaybackAllowed(false)
        lifecycle?.removeObserver(lifecycleObserver)
        lifecycle = null
        requestManager?.clear(target)
        requestManager = null
        requestState.reset()
        requestPaused = false
        setImageDrawable(null)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateActivity()
    }

    override fun onDetachedFromWindow() {
        // isAttachedToWindow remains true during this callback on some Android versions.
        updateActivity(attached = false)
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        // View's constructor can dispatch this before our fields have been initialized.
        if (lifecycle != null) updateActivity()
    }

    private fun updateActivity(attached: Boolean = isAttachedToWindow) {
        val active = attached && windowVisibility == View.VISIBLE &&
            lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) == true
        target.setPlaybackAllowed(active && animationAllowed && !AppConfig.isEInkMode)
        val request = target.request ?: return
        if (!active && request.isRunning) {
            requestPaused = true
            request.pause()
        } else if (active && requestPaused) {
            requestPaused = false
            request.begin()
        }
    }
}
