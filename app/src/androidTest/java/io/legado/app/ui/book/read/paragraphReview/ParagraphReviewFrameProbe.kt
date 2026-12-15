package io.legado.app.ui.book.read.paragraphReview

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.FrameMetrics
import android.view.MotionEvent
import android.view.Window
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.domain.model.ParagraphReviewBadge
import io.legado.app.domain.model.ParagraphReviewItem
import io.legado.app.ui.about.AboutActivity
import io.legado.app.ui.theme.LegadoTheme
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Test
import org.junit.runner.RunWith

/** 临时真机探针，仅使用本地测试素材，手势投递限制在本测试创建的 ComposeView 内。 */
@RunWith(AndroidJUnit4::class)
class ParagraphReviewFrameProbe {
    @Test fun measure() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        fun fixture(name: String): String {
            val target = File(context.cacheDir, name)
            instrumentation.context.assets.open("paragraph-review-avatar/$name").use { input ->
                target.outputStream().use { input.copyTo(it) }
            }
            return target.absolutePath
        }
        val avatar = fixture("portrait.jpg")
        val frame = fixture("frame.webp")
        val media = InstrumentationRegistry.getArguments().getString("media") == "true"
        fun row(index: Int) = ParagraphReviewItem(
            id = index.toString(), userName = "段评读者$index", avatar = avatar,
            imageUrl = avatar.takeIf { media && index % 4 == 0 },
            content = "评论 $index，山前小路忽然出现一座石桥。".repeat(1 + index % 3),
            avatarFrame = frame.takeIf { index % 3 == 0 }, likes = index.toLong(),
            floor = index.toLong(), location = "上海", createdAt = "昨天 20:20",
            badgeDetails = listOf(ParagraphReviewBadge("读者"), ParagraphReviewBadge("徽章", avatar)),
        )
        val state = ParagraphReviewUiState(items = (1..200).map { index ->
            if (index % 2 == 0) row(index) else row(index).copy(replyCount = 5, replies = listOf(row(index + 200)))
        }, page = 0, hasMore = false, quote = "山前小路忽然出现一座石桥。")
        val audio = mutableStateOf(ParagraphAudioState())
        val intent = Intent(context, AboutActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ActivityScenario.launch<AboutActivity>(intent).use { scenario ->
            val opens = mutableListOf<Long>()
            val totals = mutableListOf<Long>()
            val layout = mutableListOf<Long>()
            val draw = mutableListOf<Long>()
            val settlingFrames = mutableListOf<Long>()
            var settling = false
            var recording = false
            var dropped = 0
            val metrics = Window.OnFrameMetricsAvailableListener { _, frameMetrics, lost ->
                if (settling) settlingFrames.add(frameMetrics.getMetric(FrameMetrics.TOTAL_DURATION))
                if (recording) {
                    totals.add(frameMetrics.getMetric(FrameMetrics.TOTAL_DURATION))
                    layout.add(frameMetrics.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION))
                    draw.add(frameMetrics.getMetric(FrameMetrics.DRAW_DURATION))
                    dropped += lost
                }
            }
            val open = mutableIntStateOf(-1)
            lateinit var host: ComposeView
            scenario.onActivity { activity ->
                activity.window.addOnFrameMetricsAvailableListener(metrics, Handler(Looper.getMainLooper()))
                host = ComposeView(activity).apply {
                    setContent {
                        LegadoTheme {
                            if (open.intValue >= 0) key(open.intValue) {
                                ParagraphReviewScreen(state = state, audioState = audio, onAction = {},
                                    onAudioClick = {}, onAudioSeek = {})
                            }
                        }
                    }
                }
                activity.setContentView(host)
            }
            instrumentation.waitForIdleSync()
            repeat(7) { iteration ->
                val latch = CountDownLatch(1)
                scenario.onActivity {
                    val start = System.nanoTime()
                    host.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
                        override fun onPreDraw(): Boolean {
                            host.viewTreeObserver.removeOnPreDrawListener(this)
                            opens.add(System.nanoTime() - start)
                            latch.countDown()
                            return true
                        }
                    })
                    open.intValue = iteration
                }
                check(latch.await(10, TimeUnit.SECONDS))
                instrumentation.waitForIdleSync()
                if (iteration != 6) scenario.onActivity { open.intValue = -1 }
                instrumentation.waitForIdleSync()
            }
            val finished = CountDownLatch(1)
            scenario.onActivity {
                val clock = Choreographer.getInstance()
                var down = 0L
                var gesture = 0
                var step = 0
                clock.postFrameCallback(object : Choreographer.FrameCallback {
                    override fun doFrame(frameTimeNanos: Long) {
                        if (gesture >= 9) {
                            recording = false
                            settling = true
                            host.postDelayed({ finished.countDown() }, 2_000)
                            return
                        }
                        if (gesture == 1) recording = true
                        val now = SystemClock.uptimeMillis()
                        if (step == 0) down = now
                        if (step <= 10) {
                            val action = when (step) {
                                0 -> MotionEvent.ACTION_DOWN
                                10 -> MotionEvent.ACTION_UP
                                else -> MotionEvent.ACTION_MOVE
                            }
                            val event = MotionEvent.obtain(down, now, action, host.width * 0.55f,
                                host.height * (0.88f - step * 0.067f), 0)
                            host.dispatchTouchEvent(event)
                            event.recycle()
                        }
                        if (++step == 30) {
                            gesture++
                            step = 0
                        }
                        clock.postFrameCallback(this)
                    }
                })
            }
            check(finished.await(40, TimeUnit.SECONDS))
            scenario.onActivity { activity ->
                activity.window.removeOnFrameMetricsAvailableListener(metrics)
                fun loaded(view: android.view.View): Int = when (view) {
                    is android.widget.ImageView -> if (view.drawable != null && view.isShown) 1 else 0
                    is android.view.ViewGroup -> (0 until view.childCount).sumOf { loaded(view.getChildAt(it)) }
                    else -> 0
                }
                val count = loaded(host)
                instrumentation.sendStatus(0, Bundle().apply { putString("stream", "settledFrames=$count ") })
                if (!media) check(count > 0) { "No visible avatar frames loaded after scrolling" }
            }
            check(totals.size > 150) { "only ${totals.size} frames" }
            fun stats(values: List<Long>): String {
                val sorted = values.sorted()
                return listOf(50, 90, 95, 99, 100).joinToString("/") { sorted[(sorted.size - 1) * it / 100].div(1000).toString() }
            }
            val result = "opensUs=${opens.map { it / 1000 }} frames=${totals.size} lost=$dropped " +
                "over16=${totals.count { it > 16_666_667 }} over33=${totals.count { it > 33_333_333 }} " +
                "totalUs=${stats(totals)} layoutUs=${stats(layout)} drawUs=${stats(draw)} " +
                "settle=${settlingFrames.size} settleOver33=${settlingFrames.count { it > 33_333_333 }} settleUs=${stats(settlingFrames)}"
            instrumentation.sendStatus(0, Bundle().apply { putString("stream", result) })
        }
    }
}
