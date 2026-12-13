package io.legado.app.ui.book.read.page

import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import androidx.core.graphics.withClip
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.lib.theme.ThemeStore
import io.legado.app.ui.book.read.page.entities.PageDirection
import io.legado.app.ui.book.read.page.provider.ChapterProvider
import io.legado.app.utils.canvasrecorder.CanvasRecorderFactory
import io.legado.app.utils.canvasrecorder.recordIfNeeded

/**
 * 自动翻页
 */
class AutoPager(private val readView: ReadView) : Runnable {
    private var progress = 0
    var isRunning = false
        private set
    private var isPausing = false
    private var isEInkMode = false
    private val clock = AutoReadClock()
    private var lastTimeMillis = 0L
    private var canvasRecorder = CanvasRecorderFactory.create()
    private val paint by lazy { Paint() }


    fun start() {
        if (isRunning) return
        isRunning = true
        isEInkMode = AppConfig.isEInkMode
        readView.curPage.upSelectAble(false)
        if (!isEInkMode) paint.color = ThemeStore.accentColor
        lastTimeMillis = SystemClock.uptimeMillis()
        scheduleNext()
    }

    fun stop() {
        if (!isRunning) {
            return
        }
        isRunning = false
        isPausing = false
        isEInkMode = false
        readView.removeCallbacks(this)
        readView.curPage.upSelectAble(AppConfig.textSelectAble)
        readView.invalidate()
        reset()
        canvasRecorder.recycle()
    }

    fun pause() {
        if (!isRunning) {
            return
        }
        isPausing = true
        readView.removeCallbacks(this)
    }

    fun resume() {
        if (!isRunning || !isPausing) {
            return
        }
        isPausing = false
        lastTimeMillis = SystemClock.uptimeMillis()
        scheduleNext()
    }

    fun reset() {
        if (isEInkMode) {
            readView.removeCallbacks(this)
            scheduleNext()
        } else {
            progress = 0
            clock.reset()
            canvasRecorder.invalidate()
        }
    }

    fun upRecorder() {
        canvasRecorder.recycle()
        canvasRecorder = CanvasRecorderFactory.create()
    }

    fun onDraw(canvas: Canvas) {
        if (!isRunning || isEInkMode || readView.isScroll || progress == 0) {
            return
        }
        val width = readView.width
        canvasRecorder.recordIfNeeded(readView.nextPage)
        canvas.withClip(0, 0, width, progress) {
            canvasRecorder.draw(this)
        }
        canvas.drawRect(0f, progress - 1f, width.toFloat(), progress.toFloat(), paint)
    }

    private fun scheduleNext() {
        if (!isRunning || isPausing) return
        val speed = ReadBookConfig.autoReadSpeed.coerceAtLeast(1)
        if (isEInkMode) {
            readView.postDelayed(this, speed * 1000L)
        } else {
            val delay = clock.delayMillis(readView.height, speed)
            // 快速阅读跟随显示帧。低速时等到下一个整像素才唤醒，不刷新相同画面。
            if (delay > 16L) readView.postDelayed(this, delay) else readView.postOnAnimation(this)
        }
    }

    override fun run() {
        if (!isRunning || isPausing) return
        if (isEInkMode) {
            if (!readView.fillPage(PageDirection.NEXT)) {
                readView.callBack.autoPageStop()
            } else {
                // 翻页回调也会 reset，始终只留一个定时任务。
                reset()
            }
            return
        }
        val now = SystemClock.uptimeMillis()
        val height = readView.height
        val delta = clock.advance(now - lastTimeMillis, height, ReadBookConfig.autoReadSpeed)
        lastTimeMillis = now
        if (delta > 0) {
            if (readView.isScroll) {
                val page = readView.curPage
                val before = page.getPageOffset()
                val text = page.textPage
                page.scroll(-delta)
                // 到底时滚动会被钳回原位。排版或懒加载未完成时仍需等待后续正文。
                if (page.getPageOffset() == before && text === page.textPage && !text.isMsgPage &&
                    text.height + before <= ChapterProvider.visibleHeight + 1 &&
                    !readView.pageFactory.hasNext() && text.textChapter.isCompleted &&
                    text.textChapter.isFullyLoaded() && text === readView.currentChapter?.lastPage
                ) {
                    readView.callBack.autoPageStop()
                    return
                }
            } else {
                progress += delta
                if (progress >= height) {
                    if (!readView.fillPage(PageDirection.NEXT)) {
                        readView.callBack.autoPageStop()
                        return
                    }
                    reset()
                }
                readView.invalidate()
            }
        }
        scheduleNext()
    }
}

/** 按实际经过的毫秒累计像素，保留不足一像素的分子，避免低速滚动因浮点舍入丢步。 */
internal class AutoReadClock {
    private var remainder = 0L
    private var duration = 1000L

    fun reset() {
        remainder = 0L
    }

    private fun updateSpeed(seconds: Int) {
        val next = seconds.coerceAtLeast(1) * 1000L
        if (duration != next) {
            remainder = (remainder.toDouble() / duration * next).toLong()
            duration = next
        }
    }

    /** 返回本次应推进的整像素数，尚未布局时不累计。 */
    fun advance(elapsed: Long, height: Int, seconds: Int): Int {
        if (height <= 0 || elapsed <= 0) return 0
        updateSpeed(seconds)
        val total = remainder + elapsed * height
        remainder = total % duration
        return (total / duration).toInt()
    }

    /** 向上取整到首个能产生位移的毫秒。 */
    fun delayMillis(height: Int, seconds: Int): Long {
        if (height <= 0) return 100L
        updateSpeed(seconds)
        return (duration - remainder + height - 1) / height
    }
}
