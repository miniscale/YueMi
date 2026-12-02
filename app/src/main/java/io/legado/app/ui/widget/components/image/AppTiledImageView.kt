package io.legado.app.ui.widget.components.image

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.PointF
import android.os.AsyncTask
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Configures local-file tiling and fit bounds. SSIV owns all touch handling and decoding;
 * readiness, viewport changes and the reset button restore the initial framing.
 */
internal class AppTiledImageView(context: Context) : SubsamplingScaleImageView(context) {
    private val ownedDecoder = AppImageRegionDecoder()
    @Suppress("DEPRECATION")
    private val tasks = AppImageTaskGate(AsyncTask.THREAD_POOL_EXECUTOR)
    private val releaseLock = Mutex()
    private var released = false
    private var recycled = false
    private var tapPosition: PointF? = null
    var onOutsideImageClick: (() -> Unit)? = null

    init {
        setExecutor(tasks)
        setRegionDecoderFactory { ownedDecoder }
        setMinimumScaleType(SCALE_TYPE_CUSTOM)
        setPanLimit(PAN_LIMIT_INSIDE)
        setOrientation(ORIENTATION_USE_EXIF)
        // Also prevents SSIV's whole-image fallback for originals larger than this tile bound.
        setMaxTileSize(1024)
        setDoubleTapZoomDuration(300)
        setQuickScaleEnabled(false)
        configureBlankClicks()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun configureBlankClicks() {
        // Observe UP only: a later DOWN must not replace the tap awaiting confirmation.
        setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_UP) {
                tapPosition = PointF(event.x, event.y)
            }
            false
        }
        setOnClickListener {
            if (isReady) {
                val tap = tapPosition
                val source = tap?.let { viewToSourceCoord(it) }
                val rotated = appliedOrientation == ORIENTATION_90 || appliedOrientation == ORIENTATION_270
                if (source != null && paragraphImageIsOutside(
                        source.x, source.y, sWidth, sHeight, rotated,
                    )
                ) {
                    onOutsideImageClick?.invoke()
                }
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (!released) super.onDraw(canvas)
    }

    override fun onReady() {
        if (released) return
        super.onReady()
        fitImage()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (released) return
        super.onSizeChanged(w, h, oldw, oldh)
        if (isReady && (w != oldw || h != oldh)) fitImage()
    }

    /** Enlarge around the current viewport center using SSIV's native bounds and animation. */
    fun zoomIn() {
        zoomTo(scale * 1.5f)
    }

    /** Reduce around the current viewport center; SSIV retains its configured minimum. */
    fun zoomOut() {
        zoomTo(scale / 1.5f)
    }

    /** Display one source image pixel per screen pixel, including EXIF-rotated originals. */
    fun actualSize() {
        zoomTo(1f)
    }

    /** Restore the initial fit (or readable top position for a long strip). */
    fun resetZoom() {
        if (isReady) fitImage()
    }

    private fun zoomTo(targetScale: Float) {
        if (!isReady) return
        val sourceCenter = center ?: return
        animateScaleAndCenter(targetScale.coerceIn(minScale, maxScale), sourceCenter)?.start()
    }

    private fun fitImage() {
        val rotated = appliedOrientation == ORIENTATION_90 || appliedOrientation == ORIENTATION_270
        val sourceWidth = if (rotated) sHeight else sWidth
        val sourceHeight = if (rotated) sWidth else sHeight
        val zoom = paragraphImageZoom(sourceWidth, sourceHeight, width, height) ?: return
        setMinScale(zoom.minScale)
        setMaxScale(zoom.maxScale)
        setDoubleTapZoomScale(zoom.doubleTapScale)
        setScaleAndCenter(zoom.initialScale, PointF(sourceWidth / 2f, zoom.initialCenterY))
    }

    /** Main-only detach, also safe from AndroidView.onRelease while a tile is still decoding. */
    fun releaseImage() {
        if (released) return
        released = true
        tasks.close()
        visibility = GONE
        onOutsideImageClick = null
        tapPosition = null
        setOnClickListener(null)
        setOnTouchListener(null)
        setOnImageEventListener(null)
    }

    /** The file lease must enclose this call; SSIV View state is recycled only on Main. */
    suspend fun drainAndRecycle() = releaseLock.withLock {
        withContext(Dispatchers.Main.immediate) { releaseImage() }
        if (!recycled) {
            // Waiting only for our decoder would leave SSIV readers holding its outer lock.
            tasks.awaitDrained()
            // AsyncTask posts its result before the worker returns. A synchronous Handler fence
            // also waits for those callbacks when a frame barrier delays them; Dispatchers.Main
            // uses async messages and could otherwise recycle before a late decoder/bitmap result.
            suspendCoroutine<Unit> { continuation ->
                Handler(Looper.getMainLooper()).post { continuation.resume(Unit) }
            }
            withContext(Dispatchers.IO) { ownedDecoder.recycle() }
            withContext(Dispatchers.Main) {
                recycle()
                recycled = true
            }
        }
    }
}
