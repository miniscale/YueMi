package io.legado.app.ui.book.read.page.delegate

import android.view.MotionEvent
import io.legado.app.ui.book.read.page.ReadView
import io.legado.app.ui.book.read.page.entities.PageDirection
import io.legado.app.utils.canvasrecorder.CanvasRecorder
import io.legado.app.utils.canvasrecorder.CanvasRecorderFactory
import io.legado.app.utils.canvasrecorder.CanvasRecorderImpl
import io.legado.app.utils.screenshot

/** 点击翻页与 Scroller 共用整数起点，避免每帧都带有同一小数偏差。 */
internal fun pageTurnStartX(width: Int): Float = (width * 0.9f).toInt().toFloat()

/** 覆盖回翻依赖底图，反向拖动和非整像素接缝也保留底图。 */
internal fun coversPage(direction: PageDirection, offset: Float, width: Int, slide: Boolean): Boolean {
    if (width <= 0 || offset != offset.toInt().toFloat()) return false
    return when (direction) {
        PageDirection.NEXT -> offset >= -width && offset <= 0f
        PageDirection.PREV -> slide && offset > 0f && offset <= width
        else -> false
    }
}

abstract class HorizontalPageDelegate(readView: ReadView) : PageDelegate(readView) {

    protected var curRecorder = CanvasRecorderFactory.create()
    protected var targetRecorder = CanvasRecorderFactory.create()
    private var opaquePair = false
    private val slopSquare get() = readView.pageSlopSquare2

    override fun setDirection(direction: PageDirection) {
        super.setDirection(direction)
        setBitmap()
    }

    open fun setBitmap() {
        opaquePair = false
        val target = when (mDirection) {
            PageDirection.PREV -> prevPage
            PageDirection.NEXT -> nextPage
            else -> return
        }
        target.screenshot(targetRecorder)
        if (this is CoverPageDelegate && mDirection == PageDirection.PREV) return
        curPage.screenshot(curRecorder)
        opaquePair = target.hasOpaquePageBackground() && curPage.hasOpaquePageBackground()
    }

    /** 只在两张完整位图确实拼满当前视口时省去被遮住的正文层。 */
    internal fun coversCurrentPage(width: Int, height: Int): Boolean {
        if (!isRunning || !opaquePair || width != viewWidth || height != viewHeight) return false
        if (!coversPage(mDirection, touchX - startX, width, this is SlidePageDelegate)) return false
        fun valid(recorder: CanvasRecorder) =
            recorder is CanvasRecorderImpl && !recorder.isDirty() &&
                recorder.width == width && recorder.height == height
        return valid(curRecorder) && valid(targetRecorder)
    }

    fun upRecorder() {
        curRecorder.recycle()
        targetRecorder.recycle()
        opaquePair = false
        curRecorder = CanvasRecorderFactory.create()
        targetRecorder = CanvasRecorderFactory.create()
    }

    override fun onTouch(event: MotionEvent) {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                abortAnim()
            }

            MotionEvent.ACTION_MOVE -> {
                onScroll(event)
            }

            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> {
                onAnimStart(readView.defaultAnimationSpeed)
            }
        }
    }

    private fun onScroll(event: MotionEvent) {
        val action: Int = event.action
        val pointerUp =
            action and MotionEvent.ACTION_MASK == MotionEvent.ACTION_POINTER_UP
        val skipIndex = if (pointerUp) event.actionIndex else -1
        // 排除本次抬起的触点，计算其余触点的平均位置，用于判断移动距离。
        var sumX = 0f
        var sumY = 0f
        val count: Int = event.pointerCount
        for (i in 0 until count) {
            if (skipIndex == i) continue
            sumX += event.getX(i)
            sumY += event.getY(i)
        }
        val div = if (pointerUp) count - 1 else count
        val focusX = sumX / div
        val focusY = sumY / div
        //判断是否移动了
        if (!isMoved) {
            val deltaX = (focusX - startX).toInt()
            val deltaY = (focusY - startY).toInt()
            val distance = deltaX * deltaX + deltaY * deltaY
            isMoved = distance > slopSquare
            if (isMoved) {
                if (sumX - startX > 0) {
                    //如果上一页不存在
                    if (!hasPrev()) {
                        noNext = true
                        return
                    }
                    setDirection(PageDirection.PREV)
                } else {
                    //如果不存在表示没有下一页了
                    if (!hasNext()) {
                        noNext = true
                        return
                    }
                    setDirection(PageDirection.NEXT)
                }
                readView.setStartPoint(event.x, event.y, false)
            }
        }
        if (isMoved) {
            isCancel = if (mDirection == PageDirection.NEXT) sumX > lastX else sumX < lastX
            isRunning = true
            //设置触摸点
            readView.setTouchPoint(sumX, sumY)
        }
    }

    override fun abortAnim() {
        isStarted = false
        isMoved = false
        isRunning = false
        if (!scroller.isFinished) {
            readView.isAbortAnim = true
            scroller.abortAnimation()
            if (!isCancel) {
                readView.fillPage(mDirection)
                readView.invalidate()
            }
        } else {
            readView.isAbortAnim = false
        }
    }

    override fun nextPageByAnim(animationSpeed: Int) {
        abortAnim()
        if (!hasNext()) return
        setDirection(PageDirection.NEXT)
        val y = when {
            startY > viewHeight / 2 -> viewHeight.toFloat() * 0.9f
            else -> 1f
        }
        val x = if (this is SlidePageDelegate || this is CoverPageDelegate) {
            pageTurnStartX(viewWidth)
        } else {
            viewWidth * 0.9f
        }
        readView.setStartPoint(x, y, false)
        onAnimStart(animationSpeed)
    }

    override fun prevPageByAnim(animationSpeed: Int) {
        abortAnim()
        if (!hasPrev()) return
        setDirection(PageDirection.PREV)
        readView.setStartPoint(0f, viewHeight.toFloat(), false)
        onAnimStart(animationSpeed)
    }

    override fun onDestroy() {
        super.onDestroy()
        targetRecorder.recycle()
        curRecorder.recycle()
    }

}
