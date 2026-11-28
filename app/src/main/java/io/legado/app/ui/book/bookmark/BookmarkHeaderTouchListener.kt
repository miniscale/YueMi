package io.legado.app.ui.book.bookmark

import android.view.GestureDetector
import android.view.MotionEvent
import androidx.recyclerview.widget.RecyclerView

/** 装饰标题只响应完整轻点，滑动、长按、取消和多指手势均不改变折叠状态。 */
internal class BookmarkHeaderTouchListener(
    private val recyclerView: RecyclerView,
    private val headerPosition: (MotionEvent) -> Int,
    private val onHeaderClick: (Int) -> Unit
) : RecyclerView.SimpleOnItemTouchListener() {
    private var downPosition = RecyclerView.NO_POSITION
    private val detector = GestureDetector(recyclerView.context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                downPosition = if (recyclerView.scrollState == RecyclerView.SCROLL_STATE_IDLE) {
                    headerPosition(e)
                } else {
                    RecyclerView.NO_POSITION
                }
                return true
            }

            override fun onSingleTapUp(e: MotionEvent): Boolean {
                val position = downPosition
                downPosition = RecyclerView.NO_POSITION
                if (position == RecyclerView.NO_POSITION || position != headerPosition(e)) return false
                onHeaderClick(position)
                return true
            }
        })

    override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
        if (rv.scrollState != RecyclerView.SCROLL_STATE_IDLE ||
            e.actionMasked == MotionEvent.ACTION_POINTER_DOWN ||
            e.actionMasked == MotionEvent.ACTION_CANCEL
        ) {
            downPosition = RecyclerView.NO_POSITION
        }
        val handled = detector.onTouchEvent(e)
        // DOWN 仍交给列表处理，确保拖动可以正常开始。
        return e.actionMasked == MotionEvent.ACTION_UP && handled
    }

    override fun onRequestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        if (disallowIntercept) downPosition = RecyclerView.NO_POSITION
    }
}
