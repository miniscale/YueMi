package io.legado.app.ui.book.read.page

import android.graphics.Rect
import android.net.Uri
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerControlView
import androidx.media3.ui.PlayerView
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** 用本地静音媒体验证真实触摸分发，不依赖网络视频或把文件名当成播放状态。 */
@OptIn(UnstableApi::class)
class ReaderVideoInteractionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)

    private fun awaitState(player: ExoPlayer, expected: Int) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        var state = Player.STATE_IDLE
        while (SystemClock.uptimeMillis() < deadline) {
            main { state = player.playbackState }
            if (state == expected) return
            SystemClock.sleep(20)
        }
        assertEquals("本地测试媒体必须进入预期状态", expected, state)
    }

    private fun withReadyPlayer(check: (PlayerView, ExoPlayer) -> Unit) {
        val context = ContextThemeWrapper(instrumentation.targetContext,
            android.R.style.Theme_Material_NoActionBar)
        val media = File.createTempFile("reader-video-gesture-", ".wav", context.cacheDir)
        val samples = 8_000 * 60
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + samples); put("WAVEfmt ".toByteArray())
            putInt(16); putShort(1); putShort(1); putInt(8_000); putInt(8_000)
            putShort(1); putShort(8); put("data".toByteArray()); putInt(samples)
        }.array()
        media.outputStream().use { output ->
            output.write(header)
            output.write(ByteArray(samples) { 128.toByte() })
        }
        lateinit var view: PlayerView
        lateinit var player: ExoPlayer
        lateinit var root: View
        main {
            root = LayoutInflater.from(context).inflate(R.layout.view_reader_video_player, null)
            view = root.findViewById(R.id.reader_video_player)
            root.measure(View.MeasureSpec.makeMeasureSpec(960, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1600, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 960, 1600)
            player = ExoPlayer.Builder(context).build()
            view.player = player
            player.setMediaItem(MediaItem.fromUri(Uri.fromFile(media)))
            player.prepare()
        }
        try {
            awaitState(player, Player.STATE_READY)
            main {
                // 控制层初始为 GONE；显示后重新布局，触摸坐标必须来自实际控件而非未布局的零矩形。
                view.showController()
                root.measure(View.MeasureSpec.makeMeasureSpec(960, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1600, View.MeasureSpec.EXACTLY))
                root.layout(0, 0, 960, 1600)
            }
            check(view, player)
        } finally {
            main { view.player = null; player.release() }
            media.delete()
        }
    }

    private fun tap(view: View, time: Long, x: Float = 480f, y: Float = 700f) {
        listOf(MotionEvent.ACTION_DOWN to time, MotionEvent.ACTION_UP to time + 20).forEach { (action, at) ->
            MotionEvent.obtain(time, at, action, x, y, 0).also {
                view.dispatchTouchEvent(it)
                it.recycle()
            }
        }
    }

    private fun doubleTap(view: View) {
        val time = SystemClock.uptimeMillis()
        tap(view, time)
        tap(view, time + 100)
    }

    @Test
    fun doubleTapTogglesPauseAndResumeWithoutChangingSpeedOrPosition() = withReadyPlayer { view, player ->
        main {
            player.seekTo(10_000)
            player.setPlaybackSpeed(1.5f)
            doubleTap(view)
            assertTrue("双击画面应从暂停开始播放", player.playWhenReady)
        }
        SystemClock.sleep(ViewConfiguration.getDoubleTapTimeout().toLong() + 150)
        main {
            doubleTap(view)
            assertFalse("再次双击应暂停", player.playWhenReady)
            assertEquals(1.5f, player.playbackParameters.speed, 0f)
            assertTrue("双击不能把非零进度重置", player.currentPosition >= 10_000)
        }
    }

    @Test
    fun singleTapOnlyChangesControllerVisibility() = withReadyPlayer { view, player ->
        main { view.hideController(); tap(view, SystemClock.uptimeMillis()) }
        SystemClock.sleep(ViewConfiguration.getDoubleTapTimeout().toLong() + 150)
        main {
            val controller = view.findViewById<PlayerControlView>(androidx.media3.ui.R.id.exo_controller)
            assertTrue(controller.visibility == View.VISIBLE)
            assertFalse("单击不能更改播放状态", player.playWhenReady)
        }
    }

    @Test
    fun endedVideoCanBeReplayedByDoubleTap() = withReadyPlayer { view, player ->
        main { player.seekTo(player.duration); player.play() }
        awaitState(player, Player.STATE_ENDED)
        main {
            doubleTap(view)
            assertTrue("结束后双击应重播", player.playWhenReady)
            assertTrue("重播应回到开头", player.currentPosition < 1_000)
        }
    }

    @Test
    fun progressBarTouchesDoNotTogglePlayback() = withReadyPlayer { view, player ->
        main {
            view.showController()
            val progress = view.findViewById<View>(androidx.media3.ui.R.id.exo_progress)
            val bounds = Rect()
            progress.getDrawingRect(bounds)
            view.offsetDescendantRectToMyCoords(progress, bounds)
            assertTrue("进度触摸必须落在已布局的真实进度条内：$bounds", bounds.width() > 0 && bounds.height() > 0)
            val time = SystemClock.uptimeMillis()
            tap(view, time, bounds.exactCenterX(), bounds.exactCenterY())
            tap(view, time + 100, bounds.exactCenterX(), bounds.exactCenterY())
            assertFalse("进度条的连续点击不能被当成画面双击", player.playWhenReady)
        }
    }

    @Test
    fun speedSettingsAndSeekButtonsRemainInSharedController() = withReadyPlayer { view, player ->
        main {
            val controller = view.findViewById<PlayerControlView>(androidx.media3.ui.R.id.exo_controller)
            listOf(androidx.media3.ui.R.id.exo_playback_speed, androidx.media3.ui.R.id.exo_settings,
                androidx.media3.ui.R.id.exo_rew, androidx.media3.ui.R.id.exo_ffwd).forEach { id ->
                assertNotNull("倍速、设置和快退快进入口应恢复到控制层内", controller.findViewById<View>(id))
            }
            player.seekTo(20_000)
            val before = player.currentPosition
            controller.findViewById<View>(androidx.media3.ui.R.id.exo_rew).performClick()
            assertTrue(player.currentPosition < before)
            controller.findViewById<View>(androidx.media3.ui.R.id.exo_ffwd).performClick()
            assertTrue(player.currentPosition > before - player.seekBackIncrement)
            assertFalse("进度操作不能改变暂停状态", player.playWhenReady)
        }
    }
    @Test
    fun pictureSeekCommitsOnlyOnUpAndCancelDoesNotSeek() = withReadyPlayer { view, player ->
        main {
            player.seekTo(20_000)
            val time = SystemClock.uptimeMillis()
            fun event(action: Int, at: Long, x: Float) {
                MotionEvent.obtain(time, at, action, x, 700f, 0).also {
                    view.dispatchTouchEvent(it)
                    it.recycle()
                }
            }
            event(MotionEvent.ACTION_DOWN, time, 200f)
            event(MotionEvent.ACTION_MOVE, time + 50, 600f)
            assertEquals("拖动中只预览，不跳进度", 20_000L, player.currentPosition)
            assertTrue(view.rootView.findViewById<View>(R.id.reader_video_gesture_hint).visibility == View.VISIBLE)
            event(MotionEvent.ACTION_CANCEL, time + 100, 600f)
            assertEquals(20_000L, player.currentPosition)
            event(MotionEvent.ACTION_DOWN, time + 500, 200f)
            event(MotionEvent.ACTION_MOVE, time + 550, 600f)
            event(MotionEvent.ACTION_UP, time + 600, 600f)
            assertTrue("抬手应提交一次快进", player.currentPosition > 20_000L)
            assertFalse("拖动不能切换暂停状态", player.playWhenReady)
        }
    }

    @Test
    fun extraPointerCancelsPendingSeek() = withReadyPlayer { view, player ->
        main {
            player.seekTo(20_000)
            val time = SystemClock.uptimeMillis()
            fun single(action: Int, at: Long, x: Float) {
                MotionEvent.obtain(time, at, action, x, 700f, 0).also {
                    view.dispatchTouchEvent(it)
                    it.recycle()
                }
            }
            single(MotionEvent.ACTION_DOWN, time, 200f)
            single(MotionEvent.ACTION_MOVE, time + 50, 600f)
            val pointers = Array(2) { index -> MotionEvent.PointerProperties().apply {
                id = index
                toolType = MotionEvent.TOOL_TYPE_FINGER
            } }
            val coordinates = Array(2) { index -> MotionEvent.PointerCoords().apply {
                x = 600f + index * 50f
                y = 700f
                pressure = 1f
                size = 1f
            } }
            listOf(MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP).forEachIndexed { index, action ->
                MotionEvent.obtain(time, time + 100 + index * 50L,
                    action or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, pointers, coordinates,
                    0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0).also {
                    view.dispatchTouchEvent(it)
                    it.recycle()
                }
            }
            single(MotionEvent.ACTION_UP, time + 200, 600f)
            assertEquals("第二指加入后不能在抬手时跳进度", 20_000L, player.currentPosition)
            assertFalse(player.playWhenReady)
        }
    }

    private fun drag(view: View, x: Float, fromY: Float, toY: Float, during: () -> Unit = {}) {
        val time = SystemClock.uptimeMillis()
        listOf(Triple(MotionEvent.ACTION_DOWN, time, fromY),
            Triple(MotionEvent.ACTION_MOVE, time + 50, toY),
            Triple(MotionEvent.ACTION_UP, time + 100, toY)).forEach { (action, at, y) ->
            MotionEvent.obtain(time, at, action, x, y, 0).also {
                view.dispatchTouchEvent(it)
                it.recycle()
            }
            if (action == MotionEvent.ACTION_MOVE) during()
        }
    }

    @Test
    fun brightnessRestoresRealWindowAttributesAcrossRebind() = withReadyPlayer { view, player ->
        main {
            val picture = view as ReaderVideoPlayerView
            val inline = android.app.Dialog(view.context).window!!
            val full = android.app.Dialog(view.context).window!!
            inline.attributes = inline.attributes.apply { screenBrightness = -1f }
            full.attributes = full.attributes.apply { screenBrightness = 0.3f }
            val session = ReaderVideoGestureBrightness<android.view.Window>(
                { it.attributes.screenBrightness },
                { window, value -> window.attributes = window.attributes.apply { screenBrightness = value } },
            )
            val enabled = io.legado.app.model.VideoPlay.leftSlideBrightnessEnabled
            try {
                io.legado.app.model.VideoPlay.leftSlideBrightnessEnabled = true
                session.bind(inline)
                picture.readGestureBrightness = { session.current() ?: 0.5f }
                picture.writeGestureBrightness = { session.set(it) }
                drag(view, 200f, 800f, 400f) {
                    assertTrue(inline.attributes.screenBrightness > 0.5f)
                }
                val value = inline.attributes.screenBrightness
                session.bind(full)
                assertEquals(-1f, inline.attributes.screenBrightness, 0f)
                assertEquals(value, full.attributes.screenBrightness, 0f)
                session.bind(inline)
                assertEquals(0.3f, full.attributes.screenBrightness, 0f)
                assertEquals(value, inline.attributes.screenBrightness, 0f)
                session.release()
                assertEquals(-1f, inline.attributes.screenBrightness, 0f)
                assertFalse(player.playWhenReady)
            } finally {
                session.release()
                picture.readGestureBrightness = null
                picture.writeGestureBrightness = null
                io.legado.app.model.VideoPlay.leftSlideBrightnessEnabled = enabled
            }
        }
    }

    @Test
    fun volumeGestureUsesMusicStreamAndPreservesPrivateMute() = withReadyPlayer { view, player ->
        val manager = instrumentation.targetContext.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
        org.junit.Assume.assumeFalse(manager.isVolumeFixed)
        val stream = android.media.AudioManager.STREAM_MUSIC
        val max = manager.getStreamMaxVolume(stream)
        org.junit.Assume.assumeTrue(max > 1)
        val original = manager.getStreamVolume(stream)
        val enabled = io.legado.app.model.VideoPlay.rightSlideVolumeEnabled
        try {
            io.legado.app.model.VideoPlay.rightSlideVolumeEnabled = true
            manager.setStreamVolume(stream, 1, 0)
            main {
                player.volume = 0f
                val initial = manager.getStreamVolume(stream)
                drag(view, 800f, 800f, 400f) {
                    val actual = manager.getStreamVolume(stream)
                    assertTrue("右侧上滑应增加系统媒体音量", actual > initial)
                    assertEquals("系统音量手势不能意外解除私有静音", 0f, player.volume, 0f)
                    val hint = view.rootView.findViewById<android.widget.TextView>(R.id.reader_video_gesture_hint)
                    assertEquals(view.context.getString(R.string.reader_video_muted_volume_hint,
                        kotlin.math.round(actual * 100f / max).toInt()), hint.text.toString())
                }
                assertFalse(player.playWhenReady)
            }
        } finally {
            manager.setStreamVolume(stream, original, 0)
            io.legado.app.model.VideoPlay.rightSlideVolumeEnabled = enabled
        }
    }

    @Test
    fun disabledVerticalGesturesAndControlRowsDoNotChangeBrightness() = withReadyPlayer { view, _ ->
        main {
            val picture = view as ReaderVideoPlayerView
            var writes = 0
            picture.writeGestureBrightness = { writes++ }
            val enabled = io.legado.app.model.VideoPlay.leftSlideBrightnessEnabled
            try {
                io.legado.app.model.VideoPlay.leftSlideBrightnessEnabled = false
                drag(view, 200f, 800f, 400f)
                assertEquals(0, writes)
                io.legado.app.model.VideoPlay.leftSlideBrightnessEnabled = true
                listOf(R.id.reader_video_top_controls, R.id.reader_video_bottom_controls).forEach { id ->
                    val row = view.findViewById<View>(id)
                    val bounds = Rect()
                    row.getDrawingRect(bounds)
                    view.offsetDescendantRectToMyCoords(row, bounds)
                    assertTrue(bounds.height() > 0)
                    drag(view, bounds.left + 1f, bounds.exactCenterY(), 700f)
                    assertEquals("控制区起手后移入画面也不能变成亮度手势", 0, writes)
                }
            } finally {
                picture.writeGestureBrightness = null
                io.legado.app.model.VideoPlay.leftSlideBrightnessEnabled = enabled
            }
        }
    }

    @Test
    fun narrowVideoKeepsSeekBarUsable() {
        main {
            val context = ContextThemeWrapper(instrumentation.targetContext,
                android.R.style.Theme_Material_NoActionBar)
            val root = LayoutInflater.from(context).inflate(R.layout.view_reader_video_player, null)
            root.findViewById<PlayerView>(R.id.reader_video_player).showController()
            val width = (180 * context.resources.displayMetrics.density).toInt()
            val height = (320 * context.resources.displayMetrics.density).toInt()
            root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, width, height)
            val progress = root.findViewById<View>(androidx.media3.ui.R.id.exo_progress)
            assertTrue("窄竖视频的进度条不能被快进快退按钮挤没", progress.width >= width / 4)
        }
    }
}
