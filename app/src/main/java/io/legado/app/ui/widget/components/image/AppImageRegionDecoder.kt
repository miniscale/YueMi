package io.legado.app.ui.widget.components.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Point
import android.graphics.Rect
import android.net.Uri
import com.davemorrissey.labs.subscaleview.decoder.ImageRegionDecoder
import com.davemorrissey.labs.subscaleview.decoder.SkiaImageRegionDecoder

/**
 * 管理 SSIV 3.10 异步初始化期间的解码器生命周期，将初始化、区域解码与回收串行化。
 * 回收后拒绝迟到的 init，避免在 View.recycle() 后重新打开原图；已开始的操作会在回收前完成。
 * 实际像素解码仍委托给库中的 SkiaImageRegionDecoder。
 */
internal class AppImageRegionDecoder : ImageRegionDecoder {
    private val lifetime = AppImageLifetime()
    private var delegate: ImageRegionDecoder? = null

    override fun init(context: Context, uri: Uri): Point = lifetime.use {
        SkiaImageRegionDecoder(Bitmap.Config.ARGB_8888).also { delegate = it }.init(context, uri)
    }

    override fun decodeRegion(sRect: Rect, sampleSize: Int): Bitmap = lifetime.use {
        checkNotNull(delegate).decodeRegion(sRect, sampleSize)
    }

    override fun isReady(): Boolean = lifetime.isReady { delegate?.isReady == true }

    override fun recycle() = lifetime.release {
        delegate?.takeIf { it.isReady }?.recycle()
        delegate = null
    }
}
