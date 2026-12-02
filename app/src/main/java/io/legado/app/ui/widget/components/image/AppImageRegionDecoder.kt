package io.legado.app.ui.widget.components.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Point
import android.graphics.Rect
import android.net.Uri
import com.davemorrissey.labs.subscaleview.decoder.ImageRegionDecoder
import com.davemorrissey.labs.subscaleview.decoder.SkiaImageRegionDecoder

/**
 * Owns SSIV's decoder across its asynchronous init callback. SSIV 3.10 can deliver init after
 * View.recycle(); this terminal guard prevents a late init from reopening a disposed original.
 * All raster decoding still belongs to the library's Skia decoder.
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
