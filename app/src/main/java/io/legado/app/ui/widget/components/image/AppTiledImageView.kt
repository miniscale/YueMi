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
 * 配置本地文件分块解码和适配边界。触摸处理与解码均由 SSIV 负责；就绪、视口变化或点击重置按钮时，
 * 都会恢复初始显示位置和缩放。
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
        // 同时避免 SSIV 对尺寸超过分块上限的原图退化为整图解码。
        setMaxTileSize(1024)
        setDoubleTapZoomDuration(300)
        setQuickScaleEnabled(false)
        configureBlankClicks()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun configureBlankClicks() {
        // 只记录 UP：后续 DOWN 不能覆盖正在等待单击确认的位置。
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

    /** 以当前视口中心为基准，使用 SSIV 的原生边界和动画放大。 */
    fun zoomIn() {
        zoomTo(scale * 1.5f)
    }

    /** 以当前视口中心为基准缩小；SSIV 会遵守已配置的最小缩放值。 */
    fun zoomOut() {
        zoomTo(scale / 1.5f)
    }

    /** 按一个原图像素对应一个屏幕像素显示，并考虑 EXIF 旋转。 */
    fun actualSize() {
        zoomTo(1f)
    }

    /** 恢复初始适配状态；长条图则回到便于阅读的顶部位置。 */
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

    /** 仅在 Main 线程分离；即使 AndroidView.onRelease 发生时分块仍在解码，也可安全调用。 */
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

    /** 调用期间必须保持文件租约有效；SSIV View 状态只能在 Main 线程回收。 */
    suspend fun drainAndRecycle() = releaseLock.withLock {
        withContext(Dispatchers.Main.immediate) { releaseImage() }
        if (!recycled) {
            // 只等待自有解码器结束不够：SSIV 的读取器可能仍持有它外层的锁。
            tasks.awaitDrained()
            // AsyncTask 会先投递结果，再结束工作线程。同步 Handler 屏障也会等到这些回调完成，
            // 包括帧屏障延迟投递的回调；Dispatchers.Main 使用异步消息，否则可能在解码器或 bitmap 的迟到结果到达前就回收。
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
