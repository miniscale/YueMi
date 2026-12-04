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

/** 各列表行可提供派生状态，综合判断滚动是否空闲及对应 key 是否可见。 */
internal val LocalParagraphReviewFrameMotion = compositionLocalOf<State<Boolean>?> { null }

/** 原生 Drawable 渲染仅用于装饰性头像框。 */
@Composable
internal fun ParagraphReviewAvatarFrame(
    modifier: Modifier = Modifier,
    model: String,
    size: Dp,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val sizePx = with(LocalDensity.current) { size.roundToPx().coerceAtLeast(1) }
    val rowMotion = LocalParagraphReviewFrameMotion.current
    // Compose 1.12 将观测到的系统动效比例放在 effect context 中，而非 Local。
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
 * optionalFitCenter 会保留无法转换为 Bitmap 的平台动画 Drawable。
 * 仅用于内存缓存的 key 隔离不同 View 的可变动画和回调状态，不改变磁盘缓存 key；
 * 该 key 不得持有 View 或其 Context。
 */
internal fun paragraphReviewFrameRequestOptions(sizePx: Int, instanceKey: Any): RequestOptions =
    RequestOptions()
        .override(sizePx, sizePx)
        .optionalFitCenter()
        .set(FRAME_DRAWABLE_INSTANCE, instanceKey)

/** 在新的装饰性头像框等待列表行空闲且可见期间，保留请求身份。 */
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
 * Glide 自动调用 Animatable.start 后重新应用本组件的播放门控。
 * 停止动画不会移除已安装且可见的 Drawable，因此滚动或切到后台时仍保留当前帧。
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
        // 仅调用 setResource 时机过早：ImageViewTarget 随后还会启动动画。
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

/** 仅管理当前头像框的请求，并在重置或释放时移除生命周期观察者。 */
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
        // 电子墨水或减弱动效设置仍应允许显示静态头像框。
        // 滚动只会延迟新请求；已经解码的帧仍保留在 View 中。
        if (requestState.takePendingRequest(loadAllowed)) {
            requestPaused = false
            // 此 View 管理使用应用级 Context 创建的请求；显式生命周期和播放控制保留已完成的帧，
            // 非活跃时仅暂停仍在执行的请求，恢复活跃后继续。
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
        // 某些 Android 版本在此回调期间仍会将 isAttachedToWindow 保持为 true。
        updateActivity(attached = false)
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        // View 构造函数可能在本类字段初始化完成前分发此回调。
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
