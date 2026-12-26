package io.legado.app.ui.widget.text

import android.content.Context
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.view.animation.Interpolator
import android.widget.OverScroller
import android.widget.TextView
import kotlin.math.abs

/** 每个文本控件独立持有手势和惯性滚动状态；触摸事件仍由控件原有的父类处理。 */
internal class TextScrollDelegate(
    private val view: TextView,
    context: Context,
    private var scroller: OverScroller? = null
) : Runnable {
    private val config = ViewConfiguration.get(context)
    private val gestureDetector by lazy(LazyThreadSafetyMode.NONE) {
        GestureDetector(context, GestureListener())
    }
    private var tracker: VelocityTracker? = null
    private var disallowIntercept = true
    private var state = IDLE
    private var lastTouchY = 0
    private var lastFlingY = 0
    var maxOffset = 0
        private set

    /** 保留内容不足一屏时的负偏移，scrollTo 只限制上界。 */
    fun updateBounds() {
        val layout = view.layout ?: return
        maxOffset = layout.height + view.totalPaddingTop + view.totalPaddingBottom - view.measuredHeight
        if (maxOffset <= 0) view.scrollTo(0, 0)
    }

    /** 在父类分发前记录速度；只有嵌套拦截才依赖文本行数。 */
    fun beforeDispatch(event: MotionEvent) {
        if (view.lineCount > view.maxLines) gestureDetector.onTouchEvent(event)
        val velocity = tracker ?: VelocityTracker.obtain().also { tracker = it }
        velocity.addMovement(event)
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                setState(IDLE)
                lastTouchY = (event.y + 0.5f).toInt()
            }
            MotionEvent.ACTION_MOVE -> {
                val y = (event.y + 0.5f).toInt()
                if (state == DRAGGING || abs(lastTouchY - y) > config.scaledTouchSlop) {
                    setState(DRAGGING)
                    lastTouchY = y
                }
            }
            MotionEvent.ACTION_UP -> {
                velocity.computeCurrentVelocity(1000, config.scaledMaximumFlingVelocity.toFloat())
                val speed = velocity.yVelocity
                if (abs(speed) > config.scaledMinimumFlingVelocity) {
                    fling(-speed.toInt())
                } else {
                    setState(IDLE)
                }
                velocity.clear()
            }
            MotionEvent.ACTION_CANCEL -> velocity.clear()
        }
    }

    /** 只有越过边界才交给父布局，恰好到达端点时仍保留当前手势。 */
    fun onGestureScroll(distanceY: Float) {
        val y = view.scrollY + distanceY
        disallowIntercept = !(y < 0 || y > maxOffset)
        if (!disallowIntercept) view.parent?.requestDisallowInterceptTouchEvent(false)
    }

    /** 在父类处理完触摸后再决定是否保留手势，避免覆盖越界时对父布局的放行。 */
    fun afterTouch() {
        if (disallowIntercept && view.lineCount > view.maxLines) {
            view.parent?.requestDisallowInterceptTouchEvent(true)
        }
    }

    fun detach() {
        setState(IDLE)
        tracker?.recycle()
        tracker = null
        disallowIntercept = true
        lastTouchY = 0
    }

    private fun setState(next: Int) {
        if (state == next) return
        state = next
        if (next != SETTLING) {
            view.removeCallbacks(this)
            scroller?.abortAnimation()
        }
    }

    private fun fling(velocityY: Int) {
        val fling = scroller ?: OverScroller(view.context, QUINTIC).also { scroller = it }
        lastFlingY = 0
        setState(SETTLING)
        fling.fling(0, 0, 0, velocityY, Int.MIN_VALUE, Int.MAX_VALUE, Int.MIN_VALUE, Int.MAX_VALUE)
        postFrame()
    }

    override fun run() {
        val fling = scroller ?: return
        if (state != SETTLING || !fling.computeScrollOffset()) return
        val y = fling.currY
        val dy = y - lastFlingY
        lastFlingY = y
        val scrollY = view.scrollY
        if (dy < 0 && scrollY > 0) {
            view.scrollBy(0, dy.coerceAtLeast(-scrollY))
        } else if (dy > 0 && scrollY < maxOffset) {
            view.scrollBy(0, dy.coerceAtMost(maxOffset - scrollY))
        }
        // scrollBy 可能同步触发控件移除或中断滚动，不能再挂下一帧。
        if (state == SETTLING) postFrame()
    }

    private fun postFrame() {
        view.removeCallbacks(this)
        view.postOnAnimation(this)
    }

    private inner class GestureListener : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean {
            disallowIntercept = true
            return super.onDown(e)
        }

        override fun onScroll(
            e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float
        ): Boolean {
            onGestureScroll(distanceY)
            return true
        }
    }

    companion object {
        private const val IDLE = 0
        private const val DRAGGING = 1
        const val SETTLING = 2
        private val QUINTIC = Interpolator {
            val t = it - 1f
            t * t * t * t * t + 1f
        }
    }
}
