package io.legado.app.ui.book.read.page

import android.content.Context
import android.graphics.Rect
import android.media.AudioManager
import android.os.SystemClock
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.ui.PlayerView
import io.legado.app.R
import io.legado.app.model.VideoPlay
import kotlin.math.roundToInt

/**
 * 正文视频的画面手势层。子控件先按正常分发接收按钮和进度条操作，画面区识别单击、双击和滑动。
 * 滑动越过系统阈值后锁定方向；进度只在正常抬手时提交，亮度由页面会话管理其窗口归属。
 */
@OptIn(UnstableApi::class)
class ReaderVideoPlayerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : PlayerView(context, attrs, defStyleAttr) {
    internal var readGestureBrightness: (() -> Float)? = null
    internal var writeGestureBrightness: ((Float) -> Unit)? = null

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(event: MotionEvent): Boolean = true

        override fun onSingleTapConfirmed(event: MotionEvent): Boolean {
            performClick()
            return true
        }

        override fun onDoubleTap(event: MotionEvent): Boolean {
            val current = player ?: return false
            Util.handlePlayPauseButtonAction(current, true)
            showController()
            return true
        }
    }).apply { setIsLongpressEnabled(false) }

    private val swipe = ReaderVideoGestureState(ViewConfiguration.get(context).scaledTouchSlop.toFloat())
    private val audioManager by lazy { context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }
    private val controlBounds = Rect()
    private var handlingPictureGesture = false
    private var gesturePlayer: Player? = null
    private var gestureItem: MediaItem? = null
    private var gestureItemIndex = 0
    private var initialBrightness = 0.5f
    private var initialVolume = 0f
    private var maxVolume = 0
    private var volumeAvailable = false

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            handlingPictureGesture = player != null && useController && !isControlTouch(event.x, event.y)
            if (!handlingPictureGesture) {
                cancelPictureGesture()
                return super.onTouchEvent(event)
            }
            val current = player ?: return super.onTouchEvent(event)
            gesturePlayer = current
            gestureItem = current.currentMediaItem
            gestureItemIndex = current.currentMediaItemIndex
            swipe.start(event.x, event.y, width.toFloat(), height.toFloat(), current.currentPosition,
                current.duration, canSeek(current))
            hideGestureHint()
        }
        if (!handlingPictureGesture) return super.onTouchEvent(event)
        if (event.pointerCount > 1 || event.actionMasked == MotionEvent.ACTION_POINTER_DOWN ||
            event.actionMasked == MotionEvent.ACTION_CANCEL || !sameGestureItem()
        ) {
            cancelPictureGesture()
        } else when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val previous = swipe.mode
                swipe.move(event.x, event.y)
                if (previous == ReaderVideoGestureState.Mode.PENDING && swipe.mode != previous) {
                    cancelTapDetector()
                    parent?.requestDisallowInterceptTouchEvent(true)
                    when (swipe.mode) {
                        ReaderVideoGestureState.Mode.BRIGHTNESS -> {
                            if (!VideoPlay.leftSlideBrightnessEnabled || writeGestureBrightness == null) cancelPictureGesture()
                            else initialBrightness = readGestureBrightness?.invoke() ?: 0.5f
                        }
                        ReaderVideoGestureState.Mode.VOLUME -> {
                            if (!VideoPlay.rightSlideVolumeEnabled) cancelPictureGesture() else captureVolume()
                        }
                        else -> Unit
                    }
                }
                updateSwipe()
            }
            MotionEvent.ACTION_UP -> {
                if (swipe.mode == ReaderVideoGestureState.Mode.PENDING) gestures.onTouchEvent(event)
                val target = swipe.finish()
                val current = player
                if (target != null && current != null && canSeek(current) && sameGestureItem()) {
                    current.seekTo(target.coerceIn(0L, current.duration))
                }
                finishPictureTouch()
                return true
            }
        }
        if (swipe.mode == ReaderVideoGestureState.Mode.PENDING) gestures.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            finishPictureTouch()
        }
        return true
    }

    private fun sameGestureItem(): Boolean {
        val current = player ?: return false
        return current === gesturePlayer && current.currentMediaItem == gestureItem &&
            current.currentMediaItemIndex == gestureItemIndex
    }

    private fun canSeek(current: Player): Boolean = current.duration > 0 &&
        current.isCurrentMediaItemSeekable && current.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)

    private fun captureVolume() {
        volumeAvailable = false
        val manager = audioManager ?: return
        try {
            maxVolume = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            initialVolume = if (maxVolume > 0) manager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVolume else 0f
            volumeAvailable = maxVolume > 0 && !manager.isVolumeFixed
        } catch (_: SecurityException) {
            // 设备策略禁止访问时保留播放与静音按钮，不让音量手势中断触摸分发。
        }
    }

    private fun updateSwipe() {
        when (swipe.mode) {
            ReaderVideoGestureState.Mode.SEEK -> {
                val target = swipe.seekPosition
                showGestureHint(if (target == null) context.getString(R.string.reader_video_seek_unavailable)
                    else context.getString(R.string.reader_video_seek_hint, formatTime(target), formatTime(gesturePlayer?.duration ?: 0)))
            }
            ReaderVideoGestureState.Mode.BRIGHTNESS -> {
                val level = swipe.level(initialBrightness).coerceAtLeast(0.01f)
                writeGestureBrightness?.invoke(level)
                showGestureHint(context.getString(R.string.reader_video_brightness_hint, (level * 100).roundToInt()))
            }
            ReaderVideoGestureState.Mode.VOLUME -> updateVolume()
            else -> Unit
        }
    }

    private fun updateVolume() {
        val manager = audioManager
        if (!volumeAvailable || manager == null) {
            showGestureHint(context.getString(R.string.reader_video_volume_unavailable))
            return
        }
        try {
            val requested = (swipe.level(initialVolume) * maxVolume).roundToInt().coerceIn(0, maxVolume)
            if (manager.getStreamVolume(AudioManager.STREAM_MUSIC) != requested) {
                manager.setStreamVolume(AudioManager.STREAM_MUSIC, requested, 0)
            }
            val actual = manager.getStreamVolume(AudioManager.STREAM_MUSIC)
            // 静音按钮控制播放器私有音量；手势只调系统媒体音量，不意外解除用户的静音选择。
            val hint = if (player?.volume == 0f) R.string.reader_video_muted_volume_hint else R.string.reader_video_volume_hint
            showGestureHint(context.getString(hint, (actual * 100f / maxVolume).roundToInt()))
        } catch (_: SecurityException) {
            volumeAvailable = false
            showGestureHint(context.getString(R.string.reader_video_volume_unavailable))
        }
    }

    private fun formatTime(milliseconds: Long): String {
        val seconds = milliseconds.coerceAtLeast(0L) / 1000
        return if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
        else "%d:%02d".format(seconds / 60, seconds % 60)
    }

    private fun showGestureHint(text: String) {
        (parent as? View)?.findViewById<TextView>(R.id.reader_video_gesture_hint)?.apply {
            this.text = text
            visibility = View.VISIBLE
        }
    }

    private fun hideGestureHint() {
        (parent as? View)?.findViewById<View>(R.id.reader_video_gesture_hint)?.visibility = View.GONE
    }

    private fun isControlTouch(x: Float, y: Float): Boolean =
        listOf(R.id.reader_video_top_controls, R.id.reader_video_bottom_controls).any { id ->
            val controls = findViewById<View>(id)
            if (!isControllerFullyVisible || controls.visibility != View.VISIBLE) false else {
                controls.getDrawingRect(controlBounds)
                offsetDescendantRectToMyCoords(controls, controlBounds)
                controlBounds.contains(x.toInt(), y.toInt())
            }
        }

    private fun cancelTapDetector() {
        val now = SystemClock.uptimeMillis()
        MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0).also {
            gestures.onTouchEvent(it)
            it.recycle()
        }
    }

    private fun cancelPictureGesture() {
        cancelTapDetector()
        swipe.cancel()
        hideGestureHint()
    }

    private fun finishPictureTouch() {
        handlingPictureGesture = false
        gesturePlayer = null
        gestureItem = null
        parent?.requestDisallowInterceptTouchEvent(false)
        hideGestureHint()
    }

    override fun performClick(): Boolean = super.performClick()

    /** 重试或释放时主动取消；不依赖宿主已经完成窗口拆卸。 */
    internal fun resetGestureInteraction() {
        cancelPictureGesture()
        finishPictureTouch()
    }

    override fun onDetachedFromWindow() {
        // 退出正文或迁移全屏时取消待确认的单击，不能在旧窗口上迟到地切换控制栏或提交进度。
        resetGestureInteraction()
        super.onDetachedFromWindow()
    }
}
