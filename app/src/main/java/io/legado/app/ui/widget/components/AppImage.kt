package io.legado.app.ui.widget.components

import android.content.Context
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.bumptech.glide.Glide
import com.bumptech.glide.Priority
import com.bumptech.glide.load.resource.bitmap.DownsampleStrategy
import com.bumptech.glide.request.RequestOptions
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.request.transition.Transition
import io.legado.app.R
import io.legado.app.help.glide.ImageLoader
import io.legado.app.help.glide.OkHttpModelLoader
import io.legado.app.ui.widget.components.image.AppImageDrawableSlot
import io.legado.app.ui.widget.components.image.AppImageTargetCallbacks
import io.legado.app.ui.widget.components.image.AppImageRequestState
import io.legado.app.ui.theme.LegadoTheme

/**
 * Compose 侧的非封面图片加载入口（theme-styles.md §7.3）。
 *
 * 书籍 / 分组封面另有取图优先级，走 [AppBookCover]；本组件只负责"给一个地址，显示一张图"，
 * 订阅源图标、书源图标之类都用它。链路与 [AppBookCover] 完全一致：Glide 的 **Drawable**
 * 链路 + 按控件实际尺寸 `override` 降采样 + 离开组合即取消在途请求。
 *
 * @param model 图片地址，支持网络 url / data url / content uri / 本地路径，空值只显示 [placeholderRes]
 * @param contentDescription 无障碍描述；纯装饰图片传 `null`
 * @param placeholderRes 加载中与加载失败的兜底图；传 `null` 时加载期间不绘制任何内容
 * @param errorRes 加载失败专用兜底图，传 `null` 时失败沿用 [placeholderRes]
 * @param sourceOrigin 书源 / 订阅源的来源标识，影响网络请求头与相对路径解析
 * @param cornerRadius 圆角，传 0 表示不裁剪
 * @param contentScale 内容缩放方式，同时决定 Glide 变换，默认 `Crop`（与旧 View 版的 `centerCrop` 一致）
 * @param alignment 图片在显示区域中的对齐；非居中 Crop 由 Compose 裁切，保留原资源供其定位。
 * @param onImageDimensions 真实资源加载成功且固有宽高均有效时回调；尺寸可能已降采样，可用于计算宽高比。
 * 回调更新不会重新加载图片，占位图与错误图不触发回调。
 * @param decodeSize 可选的正像素解码尺寸；已知显示上界时可提前加载，并避免比例回调改变布局后重复请求。
 * 不传时仍按实测尺寸加载；传入后不改变布局。居中 Crop 会按解码尺寸预裁切，
 * 因此必须与最终布局保持相同宽高比；比例未知或会变化的图片应使用 Fit。
 * @param priority 仅调整 Glide 队列优先级，默认沿用请求管理器的配置。
 */
@Composable
fun AppImage(
    modifier: Modifier = Modifier,
    model: String?,
    contentDescription: String?,
    @DrawableRes placeholderRes: Int? = null,
    @DrawableRes errorRes: Int? = null,
    sourceOrigin: String? = null,
    cornerRadius: Dp = 0.dp,
    contentScale: ContentScale = ContentScale.Crop,
    alignment: Alignment = Alignment.Center,
    onImageDimensions: ((Int, Int) -> Unit)? = null,
    decodeSize: IntSize? = null,
    priority: Priority? = null,
) {
    val context = LocalContext.current
    val currentOnImageDimensions by rememberUpdatedState(onImageDimensions)
    val placeholder = remember(placeholderRes) { placeholderRes?.let { context.drawableOf(it) } }
    val error = remember(errorRes) { errorRes?.let { context.drawableOf(it) } }
    var bounds by remember { mutableStateOf(IntSize.Zero) }
    val requestSize = appImageRequestSize(bounds, decodeSize)
    val loadState = remember(model, sourceOrigin, requestSize, contentScale, alignment, priority) {
        mutableStateOf(AppImageRequestState.LOADING)
    }
    val loadedPainter = remember { AppDrawablePainter() }
    val fallbackPainter = remember { AppDrawablePainter() }
    val fallbackDrawable = if (loadState.value == AppImageRequestState.FAILED) {
        error ?: placeholder
    } else {
        placeholder
    }
    DisposableEffect(fallbackPainter, fallbackDrawable) {
        fallbackPainter.setFallback(fallbackDrawable)
        onDispose { fallbackPainter.setFallback(null) }
    }

    DisposableEffect(context, model, sourceOrigin, requestSize, contentScale, alignment, loadState, loadedPainter) {
        // 显式解码尺寸已知时无需等待测量；默认路径仍等待测量后按实际显示尺寸降采样。
        if (requestSize.width <= 0 || requestSize.height <= 0 || model.isNullOrBlank()) {
            onDispose { }
        } else {
            val requestManager = Glide.with(context)
            val target = AppImageDrawableTarget(
                painter = loadedPainter,
                requestSize = requestSize,
                onStateChanged = { loadState.value = it },
                onImageDimensions = { width, height -> currentOnImageDimensions?.invoke(width, height) },
            )
            var options = appImageRequestOptions(contentScale, requestSize, alignment, priority)
            if (sourceOrigin != null) {
                options = options.set(OkHttpModelLoader.sourceOriginOption, sourceOrigin)
            }
            ImageLoader.load(context, model)
                .apply(options)
                .into(target)

            onDispose {
                // 先同步解除 Painter 与资源的关联，再清理请求；清理时可能重入 onLoadCleared。
                target.close()
                requestManager.clear(target)
            }
        }
    }

    DisposableEffect(fallbackPainter) {
        onDispose { fallbackPainter.clearDrawable() }
    }

    Box(
        modifier = modifier
            .then(
                if (cornerRadius > 0.dp) Modifier.clip(RoundedCornerShape(cornerRadius)) else Modifier
            )
            .then(if (decodeSize == null) Modifier.onSizeChanged { bounds = it } else Modifier)
    ) {
        Image(
            painter = if (loadState.value == AppImageRequestState.DISPLAYED) loadedPainter else fallbackPainter,
            contentDescription = contentDescription,
            modifier = Modifier.fillMaxSize(),
            contentScale = contentScale,
            alignment = alignment,
        )
    }
}

/**
 * Glide 回调的具体接收者。将此适配器放在 AppImage 旁，明确回归验证的
 * 边界：onLoadCleared 返回 Glide 前，须解除同一 Painter 与资源的关联。
 */
internal class AppImageDrawableTarget(
    painter: AppDrawablePainter,
    requestSize: IntSize,
    onStateChanged: (AppImageRequestState) -> Unit,
    onImageDimensions: (Int, Int) -> Unit,
) : CustomTarget<Drawable>(requestSize.width, requestSize.height) {
    private var started = true
    private val callbacks = AppImageTargetCallbacks(painter.resourceSlot, onStateChanged) { resource ->
        if (started) startIfAnimatable(resource) else stopAnimation(resource)
        val width = resource.intrinsicWidth
        val height = resource.intrinsicHeight
        if (width > 0 && height > 0) onImageDimensions(width, height)
    }

    override fun onStart() {
        if (started) return
        started = true
        callbacks.currentResource()?.let(::startIfAnimatable)
    }

    override fun onStop() {
        if (!started) return
        started = false
        callbacks.currentResource()?.let(::stopAnimation)
    }

    private fun stopAnimation(resource: Drawable) {
        (resource as? Animatable)?.let { runCatching { it.stop() } }
        resource.setVisible(false, false)
    }

    override fun onResourceReady(resource: Drawable, transition: Transition<in Drawable>?) {
        callbacks.onResourceReady(resource)
    }

    override fun onLoadCleared(placeholder: Drawable?) {
        callbacks.onLoadCleared()
    }

    override fun onLoadFailed(errorDrawable: Drawable?) {
        callbacks.onLoadFailed()
    }

    /** 在 RequestManager.clear() 前解除资源关联，因为该调用可能同步重入 onLoadCleared。 */
    fun close() = callbacks.close()
}

/** 比例回调只改变显示尺寸；显式上界不变时复用同一请求与资源。 */
internal fun appImageRequestSize(measuredSize: IntSize, decodeSize: IntSize?): IntSize {
    require(decodeSize == null || (decodeSize.width > 0 && decodeSize.height > 0)) {
        "decodeSize must contain positive pixel dimensions"
    }
    return decodeSize ?: measuredSize
}

/** 保留尺寸降采样，并让 Glide 与 Compose 使用一致的缩放语义，避免 Fit 图片被提前裁切。 */
internal fun appImageRequestOptions(
    contentScale: ContentScale,
    requestSize: IntSize,
    alignment: Alignment = Alignment.Center,
    priority: Priority? = null,
): RequestOptions {
    val options = RequestOptions().override(requestSize.width, requestSize.height)
    if (priority != null) options.priority(priority)
    return when (contentScale) {
        ContentScale.Crop -> if (alignment == Alignment.Center) {
            options.centerCrop()
        } else {
            // Glide 居中预裁切后无法恢复顶部；只降采样，交由 Compose 按 alignment 裁切。
            options.dontTransform().downsample(DownsampleStrategy.CENTER_OUTSIDE)
        }
        ContentScale.Fit -> options.fitCenter()
        ContentScale.Inside -> options.centerInside()
        // 其余缩放由 Compose 绘制完整资源，显式清除可能继承的请求变换。
        else -> options.dontTransform()
    }
}

private fun Context.drawableOf(@DrawableRes resId: Int): Drawable? =
    ContextCompat.getDrawable(this, resId)

/**
 * 把 [Drawable] 画进 Compose 的最小 Painter 实现。
 *
 * Glide 的 Compose 集成只暴露 `GlideImage`，没有可直接复用的 Drawable→Painter；
 * 这里注册 [Drawable.Callback] 接收动图每帧的 `invalidateDrawable` 回调驱动重绘，
 * 静态图则只在换图时重绘。
 */
internal class AppDrawablePainter(drawable: Drawable? = null) : Painter() {

    /** 动画失效通知只由绘制阶段观察，不得参与固有尺寸计算。 */
    private var frameTick by mutableIntStateOf(0)
    private var resourceVersion by mutableIntStateOf(0)

    val resourceSlot = AppImageDrawableSlot<Drawable>(
        attach = { value, invalidate ->
            val callback = object : Drawable.Callback {
                override fun invalidateDrawable(who: Drawable) {
                    if (who === value) invalidate()
                }
                override fun scheduleDrawable(who: Drawable, what: Runnable, when_: Long) = Unit
                override fun unscheduleDrawable(who: Drawable, what: Runnable) = Unit
            }
            value.callback = callback
            val detach: () -> Unit = {
                value.setVisible(false, false)
                (value as? Animatable)?.let { runCatching { it.stop() } }
                if (value.callback === callback) value.callback = null
            }
            detach
        },
        detachUnattached = ::releaseUnattachedDrawable,
        onFrameInvalidated = { frameTick++ },
        onResourceChanged = { resourceVersion++ },
    )

    init {
        resourceSlot.show(drawable)
    }

    fun setFallback(drawable: Drawable?) = resourceSlot.setFallback(drawable)

    fun clearDrawable() {
        resourceSlot.clearResource()
        resourceSlot.setFallback(null)
    }

    private fun releaseUnattachedDrawable(value: Drawable) {
        value.setVisible(false, false)
        (value as? Animatable)?.let { runCatching { it.stop() } }
        value.callback = null
    }

    /**
     * Drawable 的固有尺寸；拿不到有效值（0 / -1）时上报 [Size.Unspecified]。
     *
     * 这一条是 View 版没有的依赖：ImageView 用控件尺寸 + scaleType 绘制，从不看 Drawable 的固有尺寸；
     * 而 Compose 侧 `Image(painter, contentScale = Crop/Fit)` 会拿这个尺寸算缩放比例——固有尺寸为 0 时
     * 比例会算成 NaN / 0，结果是"图取到了但整块封面画不出来"。上报 Unspecified 后 Compose 直接按
     * 控件尺寸铺满绘制，不会再有这个失败面。
     */
    override val intrinsicSize: Size
        @Suppress("UNUSED_EXPRESSION")
        get() {
            resourceVersion
            val current = resourceSlot.drawable ?: return Size.Unspecified
            val width = current.intrinsicWidth
            val height = current.intrinsicHeight
            return if (width > 0 && height > 0) {
                Size(width.toFloat(), height.toFloat())
            } else {
                Size.Unspecified
            }
        }

    override fun DrawScope.onDraw() {
        @Suppress("UNUSED_EXPRESSION")
        frameTick
        @Suppress("UNUSED_EXPRESSION")
        resourceVersion
        if (size.width <= 0f || size.height <= 0f) return
        val current = resourceSlot.drawable ?: return
        current.setBounds(0, 0, size.width.toInt(), size.height.toInt())
        drawIntoCanvas { canvas -> current.draw(canvas.nativeCanvas) }
    }
}

/**
 * 动图（GIF / Animated WebP / AnimatedImageDrawable）载入后要显式开始播放：
 * View 版由 ImageView 调 `setVisible(true, true)` 触发，Compose 侧没有这一层，得自己来。
 */
internal fun startIfAnimatable(drawable: Drawable?) {
    val animatable = drawable as? Animatable ?: return
    drawable.setVisible(true, true)
    runCatching { animatable.start() }
}

// ── 预览（navigation-preview.md §10.1 强制）────────────────────────────────

@Preview(name = "占位图", showBackground = true)
@Composable
private fun AppImagePlaceholderPreview() {
    LegadoTheme {
        AppImage(
            modifier = Modifier.size(50.dp),
            model = null,
            contentDescription = null,
            placeholderRes = R.drawable.image_rss,
            cornerRadius = 12.dp,
        )
    }
}
