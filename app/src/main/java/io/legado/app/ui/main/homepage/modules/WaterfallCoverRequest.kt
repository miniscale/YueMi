package io.legado.app.ui.main.homepage.modules

import android.graphics.drawable.Drawable
import com.bumptech.glide.RequestBuilder
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.load.resource.bitmap.DownsampleStrategy
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target

/**
 * 从显示请求取未裁切图片的比例；请求尺寸来自控件测量，最终裁切由 Compose 的 Crop 完成。
 * CENTER_OUTSIDE 保留填满控件所需的像素；极端比例的另一边可能超出控件，并非固定像素上限。
 * 不创建额外的原图探测请求；没有尺寸回调的既有调用保持原请求配置。
 */
internal fun waterfallCoverRequestBuilder(
    request: RequestBuilder<Drawable>,
    listener: WaterfallCoverSizeListener?,
): RequestBuilder<Drawable> = if (listener == null) {
    request
} else {
    request.dontTransform()
        .downsample(DownsampleStrategy.CENTER_OUTSIDE)
        .addListener(listener)
}

/** 只传递尺寸比例，不持有 Glide 管理的 Drawable，也不消费显示请求的资源。 */
internal class WaterfallCoverSizeListener(
    private val onAspectRatioReady: (Float) -> Unit,
) : RequestListener<Drawable> {
    override fun onLoadFailed(
        e: GlideException?,
        model: Any?,
        target: Target<Drawable>?,
        isFirstResource: Boolean,
    ): Boolean = false

    override fun onResourceReady(
        resource: Drawable,
        model: Any,
        target: Target<Drawable>?,
        dataSource: DataSource,
        isFirstResource: Boolean,
    ): Boolean {
        val width = resource.intrinsicWidth
        val height = resource.intrinsicHeight
        if (width > 0 && height > 0) {
            onAspectRatioReady(width.toFloat() / height.toFloat())
        }
        return false
    }
}
