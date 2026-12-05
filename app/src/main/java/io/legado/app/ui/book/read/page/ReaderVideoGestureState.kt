package io.legado.app.ui.book.read.page

import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * 不依赖 Android 的单指滑动状态机。方向越过触摸阈值后锁定，进度只在正常抬手时提交。
 * 取消后必须重新按下才能开始，避免第二指或宿主取消后发生迟到的 seek。
 */
internal class ReaderVideoGestureState(private val touchSlop: Float) {
    enum class Mode { PENDING, SEEK, BRIGHTNESS, VOLUME, CANCELLED }

    var mode = Mode.CANCELLED
        private set
    var seekPosition: Long? = null
        private set
    private var startX = 0f
    private var startY = 0f
    private var width = 1f
    private var height = 1f
    private var position = 0L
    private var duration = 0L
    private var seekable = false
    private var verticalDelta = 0f

    /** 所有数值均为按下瞬间的快照，不随播放进度或窗口尺寸漂移。 */
    fun start(x: Float, y: Float, width: Float, height: Float, position: Long, duration: Long, seekable: Boolean) {
        startX = x
        startY = y
        this.width = width.coerceAtLeast(1f)
        this.height = height.coerceAtLeast(1f)
        this.position = position.coerceAtLeast(0L)
        this.duration = duration
        this.seekable = seekable && duration > 0L
        verticalDelta = 0f
        seekPosition = null
        mode = Mode.PENDING
    }

    fun move(x: Float, y: Float) {
        if (mode == Mode.CANCELLED) return
        val dx = x - startX
        val dy = y - startY
        if (!dx.isFinite() || !dy.isFinite()) { cancel(); return }
        if (mode == Mode.PENDING) {
            if (maxOf(abs(dx), abs(dy)) <= touchSlop) return
            mode = if (abs(dx) >= abs(dy)) Mode.SEEK
            else if (startX < width / 2f) Mode.BRIGHTNESS else Mode.VOLUME
        }
        if (mode == Mode.SEEK && seekable) {
            // 满宽最多移动两分钟，短视频按其时长缩放；使用 Double 避免 Long 加法溢出。
            val span = minOf(duration, 120_000L)
            seekPosition = (position.toDouble() + dx / width * span.toDouble())
                .coerceIn(0.0, duration.toDouble()).roundToLong()
        }
        verticalDelta = -dy / height
    }

    fun level(initial: Float): Float = (initial + verticalDelta).coerceIn(0f, 1f)

    fun finish(): Long? {
        val result = if (mode == Mode.SEEK) seekPosition else null
        cancel()
        return result
    }

    fun cancel() {
        mode = Mode.CANCELLED
        seekPosition = null
    }
}

/**
 * 为同一播放会话管理临时窗口亮度。换窗口前归还原值，再把会话值迁到新窗口。
 * 仅当窗口仍保留本类最后写入值时恢复，避免覆盖阅读页后来应用的亮度配置。
 */
internal class ReaderVideoGestureBrightness<T : Any>(
    private val read: (T) -> Float,
    private val write: (T, Float) -> Unit,
) {
    private var target: T? = null
    private var original = -1f
    private var lastWritten: Float? = null
    private var sessionValue: Float? = null

    fun bind(next: T?) {
        if (target === next) return
        restore()
        target = next
        if (next != null) {
            original = read(next)
            sessionValue?.let { set(it) }
        }
    }

    fun current(): Float? = target?.let(read)?.takeIf { it in 0f..1f }

    fun set(value: Float) {
        val current = target ?: return
        if (!value.isFinite()) return
        val level = value.coerceIn(0.01f, 1f)
        val currentValue = read(current)
        if (lastWritten == null || currentValue != lastWritten) original = currentValue
        write(current, level)
        lastWritten = level
        sessionValue = level
    }

    private fun restore() {
        target?.let { current ->
            if (lastWritten != null && read(current) == lastWritten) write(current, original)
        }
        target = null
        lastWritten = null
    }

    fun release() {
        restore()
        sessionValue = null
    }
}
