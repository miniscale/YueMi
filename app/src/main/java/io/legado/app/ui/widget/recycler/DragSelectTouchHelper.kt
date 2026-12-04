/*
 * Copyright 2020 Mupceet
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.legado.app.ui.widget.recycler

import android.content.res.Resources
import android.text.TextUtils
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import androidx.core.view.ViewCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.RecyclerView.OnItemTouchListener
import io.legado.app.BuildConfig
import io.legado.app.ui.widget.recycler.DragSelectTouchHelper.AdvanceCallback.Mode
import io.legado.app.utils.DebugLog
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * @author mupceet
 *                        !autoChangeMode           +-------------------+     inactiveSelect()
 *           +------------------------------------> |                   | <--------------------+
 *           |                                      |      普通         |                      |
 *           |        activeDragSelect(position)    |                   | activeSlideSelect()  |
 *           |      +------------------------------ |                   | ----------+          |
 *           |      v                               +-------------------+           v          |
 *  +-------------------+                              autoChangeMode     +-----------------------+
 *  |  从普通模式拖选   | ----------------------------------------------> |                       |
 *  +-------------------+                                                 |                       |
 *  |                   |                                                 |                       |
 *  |                   | activeDragSelect(position) && allowDragInSlide  |        滑动选择       |
 *  |                   | <---------------------------------------------- |                       |
 *  |  从滑动模式拖选   |                                                 |                       |
 *  |                   |                                                 |                       |
 *  |                   | ----------------------------------------------> |                       |
 *  +-------------------+                                                 +-----------------------+
 */
@Suppress("unused", "MemberVisibilityCanBePrivate", "DEPRECATION")
class DragSelectTouchHelper(
    /**
     * 由开发者提供的回调，用于控制 DragSelectTouchHelper 的行为。
     */
    private val mCallback: Callback,
) {

    companion object {
        private const val TAG = "DSTH"
        private const val MAX_HOTSPOT_RATIO = 0.5f
        private val DEFAULT_EDGE_TYPE = EdgeType.INSIDE_EXTEND
        private const val DEFAULT_HOTSPOT_RATIO = 0.2f
        private const val DEFAULT_HOTSPOT_OFFSET = 0
        private const val DEFAULT_MAX_SCROLL_VELOCITY = 10
        private const val SELECT_STATE_NORMAL = 0x00
        private const val SELECT_STATE_SLIDE = 0x01
        private const val SELECT_STATE_DRAG_FROM_NORMAL = 0x10
        private const val SELECT_STATE_DRAG_FROM_SLIDE = 0x11
    }

    private val mDisplayMetrics: DisplayMetrics = Resources.getSystem().displayMetrics

    /**
     * 滑动选择区域的左边界。
     */
    private var mSlideAreaLeft = 0f

    /**
     * 滑动选择区域的右边界。
     */
    private var mSlideAreaRight = 0f

    /**
     * 热区高度占 RecyclerView 高度的比例。
     */
    private var mHotspotHeightRatio = 0f

    /**
     * 热区高度。
     */
    private var mHotspotHeight = 0f

    /**
     * 热区偏移量。
     */
    private var mHotspotOffset = 0f

    /**
     * 移出顶部热区上边界后是否继续滚动。
     */
    private var mScrollAboveTopRegion = false

    /**
     * 移出底部热区下边界后是否继续滚动。
     */
    private var mScrollBelowBottomRegion = false

    /**
     * 自动滚动的最大速度。
     */
    private var mMaximumVelocity = 0

    /**
     * 拖动选择结束后是否自动进入滑动选择模式。
     */
    private var mShouldAutoChangeState = false

    /**
     * 是否允许在滑动选择模式下进行拖动选择。
     */
    private var mIsAllowDragInSlideState = false
    private var mRecyclerView: RecyclerView? = null

    /**
     * 热区边界坐标。
     */
    private var mTopRegionFrom = -1f
    private var mTopRegionTo = -1f
    private var mBottomRegionFrom = -1f
    private var mBottomRegionTo = -1f
    private val mOnLayoutChangeListener =
        View.OnLayoutChangeListener { v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (oldLeft != left || oldRight != right || oldTop != top || oldBottom != bottom) {
                if (v === mRecyclerView) {
                    Logger.i(
                        "onLayoutChange:new: "
                                + left + " " + top + " " + right + " " + bottom
                    )
                    Logger.i(
                        "onLayoutChange:old: "
                                + oldLeft + " " + oldTop + " " + oldRight + " " + oldBottom
                    )
                    init(bottom - top)
                }
            }
        }

    /**
     * 当前选择模式。
     */
    private var mSelectState = SELECT_STATE_NORMAL

    /**
     * 是否位于顶部热区。
     */
    private var mIsInTopHotspot = false

    /**
     * 是否位于底部热区。
     */
    private var mIsInBottomHotspot = false

    /**
     * 是否正在自动滚动。
     */
    private var mIsScrolling = false

    /**
     * 当前每帧的实际滚动距离。
     */
    private var mScrollDistance = 0

    /**
     * 手势开始时的参考坐标，用于避免反向滚动。
     */
    private var mDownY = Float.MIN_VALUE

    /**
     * 上一次触摸事件的参考坐标。
     */
    private var mLastX = Float.MIN_VALUE
    private var mLastY = Float.MIN_VALUE

    /**
     * 选择范围及其上一次实际边界的位置。
     */
    private var mStart = RecyclerView.NO_POSITION
    private var mEnd = RecyclerView.NO_POSITION
    private var mLastRealStart = RecyclerView.NO_POSITION
    private var mLastRealEnd = RecyclerView.NO_POSITION
    private var mSlideStateStartPosition = RecyclerView.NO_POSITION
    private var mHaveCalledSelectStart = false
    private val mScrollRunnable: Runnable by lazy {
        object : Runnable {
            override fun run() {
                if (mIsScrolling) {
                    scrollBy(mScrollDistance)
                    ViewCompat.postOnAnimation(mRecyclerView!!, this)
                }
            }
        }
    }
    private val mOnItemTouchListener: OnItemTouchListener by lazy {
        object : OnItemTouchListener {
            override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
                Logger.d(
                    "onInterceptTouchEvent: x:" + e.x + ",y:" + e.y
                            + ", " + MotionEvent.actionToString(e.action)
                )
                val adapter = rv.adapter
                if (adapter == null || adapter.itemCount == 0) {
                    return false
                }
                var intercept = false
                val action = e.action
                when (action and MotionEvent.ACTION_MASK) {
                    MotionEvent.ACTION_DOWN -> {
                        mDownY = e.y
                        // 在移动前调用选择开始回调
                        if (mSelectState == SELECT_STATE_SLIDE && isInSlideArea(e)) {
                            mSlideStateStartPosition = getItemPosition(rv, e)
                            if (mSlideStateStartPosition != RecyclerView.NO_POSITION) {
                                mCallback.onSelectStart(mSlideStateStartPosition)
                                mHaveCalledSelectStart = true
                            }
                            intercept = true
                        }
                    }
                    MotionEvent.ACTION_MOVE -> if (mSelectState == SELECT_STATE_DRAG_FROM_NORMAL
                        || mSelectState == SELECT_STATE_DRAG_FROM_SLIDE
                    ) {
                        Logger.i("onInterceptTouchEvent: drag mode move")
                        intercept = true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (mSelectState == SELECT_STATE_DRAG_FROM_NORMAL
                            || mSelectState == SELECT_STATE_DRAG_FROM_SLIDE
                        ) {
                            intercept = true
                        }
                        // 手指尚未移动便已抬起
                        if (mSlideStateStartPosition != RecyclerView.NO_POSITION) {
                            selectFinished(mSlideStateStartPosition)
                            mSlideStateStartPosition = RecyclerView.NO_POSITION
                        }
                        // 选择已触发
                        if (mStart != RecyclerView.NO_POSITION) {
                            selectFinished(mEnd)
                        }
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        if (mSlideStateStartPosition != RecyclerView.NO_POSITION) {
                            selectFinished(mSlideStateStartPosition)
                            mSlideStateStartPosition = RecyclerView.NO_POSITION
                        }
                        if (mStart != RecyclerView.NO_POSITION) {
                            selectFinished(mEnd)
                        }
                    }
                    else -> {
                    }
                }
                // 仅在选择触发时拦截事件
                Logger.d("intercept result: $intercept")
                return intercept
            }

            override fun onTouchEvent(rv: RecyclerView, e: MotionEvent) {
                if (!isActivated) {
                    return
                }
                Logger.d(
                    "onTouchEvent: x:" + e.x + ",y:" + e.y
                            + ", " + MotionEvent.actionToString(e.action)
                )
                val action = e.action
                when (action and MotionEvent.ACTION_MASK) {
                    MotionEvent.ACTION_MOVE -> {
                        if (mSlideStateStartPosition != RecyclerView.NO_POSITION) {
                            selectFirstItem(mSlideStateStartPosition)
                            // 选择已触发
                            mSlideStateStartPosition = RecyclerView.NO_POSITION
                            Logger.i("onTouchEvent: after slide mode down")
                        }
                        processAutoScroll(e)
                        if (!mIsInTopHotspot && !mIsInBottomHotspot) {
                            updateSelectedRange(rv, e)
                        }
                    }
                    MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> {
                        if (mSlideStateStartPosition != RecyclerView.NO_POSITION) {
                            selectFirstItem(mSlideStateStartPosition)
                            // 选择已触发
                            mSlideStateStartPosition = RecyclerView.NO_POSITION
                            Logger.i("onTouchEvent: after slide mode down")
                        }
                        if (!mIsInTopHotspot && !mIsInBottomHotspot) {
                            updateSelectedRange(rv, e)
                        }
                        selectFinished(mEnd)
                    }
                }
            }

            override fun onRequestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
                if (disallowIntercept) {
                    inactiveSelect()
                }
            }
        }
    }

    init {
        setHotspotRatio(DEFAULT_HOTSPOT_RATIO)
        setHotspotOffset(DEFAULT_HOTSPOT_OFFSET)
        setMaximumVelocity(DEFAULT_MAX_SCROLL_VELOCITY)
        setEdgeType(DEFAULT_EDGE_TYPE)
        setAutoEnterSlideState(false)
        setAllowDragInSlideState(false)
        setSlideArea(0, 0)
    }

    /**
     * 将 DragSelectTouchHelper 绑定到指定的 RecyclerView。若此前已绑定，
     * 则先移除旧 RecyclerView 上的触摸监听器。调用时可传入
     * `null`，解除与当前 RecyclerView 的绑定。
     *
     * @param recyclerView 要绑定此辅助器的 RecyclerView 实例；
     * 传入 `null` 可将 DragSelectTouchHelper 从
     * 当前 RecyclerView 上解绑。
     */
    fun attachToRecyclerView(recyclerView: RecyclerView?) {
        if (mRecyclerView === recyclerView) {
            return  // 无需处理
        }
        mRecyclerView?.removeOnItemTouchListener(mOnItemTouchListener)
        mRecyclerView = recyclerView
        mRecyclerView?.let {
            it.addOnItemTouchListener(mOnItemTouchListener)
            it.addOnLayoutChangeListener(mOnLayoutChangeListener)
        }
    }

    /**
     * 启用滑动选择模式。
     */
    fun activeSlideSelect() {
        activeSelectInternal(RecyclerView.NO_POSITION)
    }

    /**
     * 从指定条目位置启用拖动选择模式，通常在长按时调用。
     *
     * @param position 起始选中条目的位置。
     */
    fun activeDragSelect(position: Int) {
        activeSelectInternal(position)
    }

    /**
     * 退出选择模式。
     */
    fun inactiveSelect() {
        if (isActivated) {
            selectFinished(mEnd)
        } else {
            selectFinished(RecyclerView.NO_POSITION)
        }
        Logger.logSelectStateChange(mSelectState, SELECT_STATE_NORMAL)
        mSelectState = SELECT_STATE_NORMAL
    }

    /**
     * 判断是否处于选择模式。
     *
     * @return 处于选择模式时返回 true。
     */
    val isActivated: Boolean
        get() = mSelectState != SELECT_STATE_NORMAL

    /**
     * 按 RecyclerView 高度的比例设置热区高度。
     *
     * @param ratio 范围为 (0, 0.5)。
     * @return 当前选择辅助器，便于链式设置。
     */
    fun setHotspotRatio(ratio: Float): DragSelectTouchHelper {
        mHotspotHeightRatio = ratio
        return this
    }

    /**
     * 设置热区高度。
     *
     * @param hotspotHeight 热区高度，单位为 dp。
     * @return 当前选择辅助器，便于链式设置。
     */
    fun setHotspotHeight(hotspotHeight: Int): DragSelectTouchHelper {
        mHotspotHeight = dp2px(hotspotHeight.toFloat()).toFloat()
        return this
    }

    /**
     * 设置热区偏移量，无特殊需求时无需设置。
     *
     * @param hotspotOffset 热区偏移量，单位为 dp。
     * @return 当前选择辅助器，便于链式设置。
     */
    fun setHotspotOffset(hotspotOffset: Int): DragSelectTouchHelper {
        mHotspotOffset = dp2px(hotspotOffset.toFloat()).toFloat()
        return this
    }

    /**
     * 设置触发自动滚动的边缘类型，可选值为：
     *
     *  * [EdgeType.INSIDE]：仅响应宿主视图边界内的触摸，
     * 触摸位置移出视图边界时，
     * 停止滚动。
     *  * [EdgeType.INSIDE_EXTEND]：从视图边界内触发滚动后，
     * 触摸位置移出宿主视图边界时仍继续滚动。
     *
     *
     * @param type 使用的边缘类型。
     * @return 当前选择辅助器，便于链式设置。
     */
    fun setEdgeType(type: EdgeType?): DragSelectTouchHelper {
        when (type) {
            EdgeType.INSIDE -> {
                mScrollAboveTopRegion = false
                mScrollBelowBottomRegion = false
            }
            EdgeType.INSIDE_EXTEND -> {
                mScrollAboveTopRegion = true
                mScrollBelowBottomRegion = true
            }
            else -> {
                mScrollAboveTopRegion = true
                mScrollBelowBottomRegion = true
            }
        }
        return this
    }

    /**
     * 设置滑动选择区域的起止位置，已考虑 RTL 布局
     *
     * @param startDp 滑动选择区域的起点，单位为 dp
     * @param endDp   滑动选择区域的终点，单位为 dp
     * @return 当前选择辅助器，便于链式设置。
     */
    fun setSlideArea(startDp: Int, endDp: Int): DragSelectTouchHelper {
        if (!isRtl) {
            mSlideAreaLeft = dp2px(startDp.toFloat()).toFloat()
            mSlideAreaRight = dp2px(endDp.toFloat()).toFloat()
        } else {
            val displayWidth = mDisplayMetrics.widthPixels
            mSlideAreaLeft = displayWidth - dp2px(endDp.toFloat()).toFloat()
            mSlideAreaRight = displayWidth - dp2px(startDp.toFloat()).toFloat()
        }
        return this
    }

    /**
     * 设置滚动的最大速度
     *
     * @param velocity 每帧的最大滚动距离，按显示密度换算为像素
     * @return 当前选择辅助器，便于链式设置。
     */
    fun setMaximumVelocity(velocity: Int): DragSelectTouchHelper {
        mMaximumVelocity = (velocity * mDisplayMetrics.density + 0.5f).toInt()
        return this
    }

    /**
     * 设置拖动选择结束后是否自动进入滑动选择模式。
     * 适用于线性布局的 RecyclerView。
     *
     * @param autoEnterSlideState 是否自动进入滑动选择模式
     * @return 当前选择辅助器，便于链式设置。
     */
    fun setAutoEnterSlideState(autoEnterSlideState: Boolean): DragSelectTouchHelper {
        mShouldAutoChangeState = autoEnterSlideState
        return this
    }

    /**
     * 设置是否允许在滑动选择模式下进行拖动选择。
     * 适用于线性布局的 RecyclerView。
     *
     * @param allowDragInSlideState 是否允许在滑动选择模式下进行拖动选择
     * @return 当前选择辅助器，便于链式设置。
     */
    fun setAllowDragInSlideState(allowDragInSlideState: Boolean): DragSelectTouchHelper {
        mIsAllowDragInSlideState = allowDragInSlideState
        return this
    }

    private fun init(rvHeight: Int) {
        if (mHotspotOffset >= rvHeight * MAX_HOTSPOT_RATIO) {
            mHotspotOffset = rvHeight * MAX_HOTSPOT_RATIO
        }
        // 未设置热区高度时，使用 RecyclerView 高度乘以比例
        if (mHotspotHeight <= 0) {
            if (mHotspotHeightRatio <= 0 || mHotspotHeightRatio >= MAX_HOTSPOT_RATIO) {
                mHotspotHeightRatio = DEFAULT_HOTSPOT_RATIO
            }
            mHotspotHeight = rvHeight * mHotspotHeightRatio
        } else {
            if (mHotspotHeight >= rvHeight * MAX_HOTSPOT_RATIO) {
                mHotspotHeight = rvHeight * MAX_HOTSPOT_RATIO
            }
        }
        mTopRegionFrom = mHotspotOffset
        mTopRegionTo = mTopRegionFrom + mHotspotHeight
        mBottomRegionTo = rvHeight - mHotspotOffset
        mBottomRegionFrom = mBottomRegionTo - mHotspotHeight
        if (mTopRegionTo > mBottomRegionFrom) {
            mBottomRegionFrom = (rvHeight shr 1.toFloat().toInt()).toFloat()
            mTopRegionTo = mBottomRegionFrom
        }
        Logger.d(
            "Hotspot: [" + mTopRegionFrom + ", " + mTopRegionTo + "], ["
                    + mBottomRegionFrom + ", " + mBottomRegionTo + "]"
        )
    }

    private fun activeSelectInternal(position: Int) {
        // 热区所需尺寸可能延迟获得，因此在此处初始化
        mRecyclerView?.let {
            init(it.height)
        }
        if (position == RecyclerView.NO_POSITION) {
            Logger.logSelectStateChange(mSelectState, SELECT_STATE_SLIDE)
            mSelectState = SELECT_STATE_SLIDE
        } else {
            if (!mHaveCalledSelectStart) {
                mCallback.onSelectStart(position)
                mHaveCalledSelectStart = true
            }
            if (mSelectState == SELECT_STATE_SLIDE) {
                if (mIsAllowDragInSlideState && selectFirstItem(position)) {
                    Logger.logSelectStateChange(mSelectState, SELECT_STATE_DRAG_FROM_SLIDE)
                    mSelectState = SELECT_STATE_DRAG_FROM_SLIDE
                }
            } else if (mSelectState == SELECT_STATE_NORMAL) {
                if (selectFirstItem(position)) {
                    Logger.logSelectStateChange(mSelectState, SELECT_STATE_DRAG_FROM_NORMAL)
                    mSelectState = SELECT_STATE_DRAG_FROM_NORMAL
                }
            } else {
                Logger.e("activeSelect in unexpected state: $mSelectState")
            }
        }
    }

    private fun selectFirstItem(position: Int): Boolean {
        val selectFirstItemSucceed = mCallback.onSelectChange(position, true)
        // 仅在首个条目可选中时启用拖动选择功能
        if (selectFirstItemSucceed) {
            mStart = position
            mEnd = position
            mLastRealStart = position
            mLastRealEnd = position
        }
        return selectFirstItemSucceed
    }

    private fun updateSelectedRange(rv: RecyclerView, e: MotionEvent) {
        updateSelectedRange(rv, e.x, e.y)
    }

    private fun updateSelectedRange(rv: RecyclerView, x: Float, y: Float) {
        val position = getItemPosition(rv, x, y)
        if (position != RecyclerView.NO_POSITION && mEnd != position) {
            mEnd = position
            notifySelectRangeChange()
        }
    }

    private fun notifySelectRangeChange() {
        if (mStart == RecyclerView.NO_POSITION || mEnd == RecyclerView.NO_POSITION) {
            return
        }
        val newStart: Int = min(mStart, mEnd)
        val newEnd: Int = max(mStart, mEnd)
        if (mLastRealStart == RecyclerView.NO_POSITION || mLastRealEnd == RecyclerView.NO_POSITION) {
            if (newEnd - newStart == 1) {
                notifySelectChange(newStart, newStart, true)
            } else {
                notifySelectChange(newStart, newEnd, true)
            }
        } else {
            if (newStart > mLastRealStart) {
                notifySelectChange(mLastRealStart, newStart - 1, false)
            } else if (newStart < mLastRealStart) {
                notifySelectChange(newStart, mLastRealStart - 1, true)
            }
            if (newEnd > mLastRealEnd) {
                notifySelectChange(mLastRealEnd + 1, newEnd, true)
            } else if (newEnd < mLastRealEnd) {
                notifySelectChange(newEnd + 1, mLastRealEnd, false)
            }
        }
        mLastRealStart = newStart
        mLastRealEnd = newEnd
    }

    private fun notifySelectChange(start: Int, end: Int, newState: Boolean) {
        for (i in start..end) {
            mCallback.onSelectChange(i, newState)
        }
    }

    private fun selectFinished(lastItem: Int) {
        if (lastItem != RecyclerView.NO_POSITION) {
            mCallback.onSelectEnd(lastItem)
        }
        mStart = RecyclerView.NO_POSITION
        mEnd = RecyclerView.NO_POSITION
        mLastRealStart = RecyclerView.NO_POSITION
        mLastRealEnd = RecyclerView.NO_POSITION
        mHaveCalledSelectStart = false
        mIsInTopHotspot = false
        mIsInBottomHotspot = false
        stopAutoScroll()
        when (mSelectState) {
            SELECT_STATE_DRAG_FROM_NORMAL -> mSelectState = if (mShouldAutoChangeState) {
                Logger.logSelectStateChange(
                    mSelectState,
                    SELECT_STATE_SLIDE
                )
                SELECT_STATE_SLIDE
            } else {
                Logger.logSelectStateChange(
                    mSelectState,
                    SELECT_STATE_NORMAL
                )
                SELECT_STATE_NORMAL
            }
            SELECT_STATE_DRAG_FROM_SLIDE -> {
                Logger.logSelectStateChange(mSelectState, SELECT_STATE_SLIDE)
                mSelectState = SELECT_STATE_SLIDE
            }
            else -> {
            }
        }
    }

    /**
     * 处理触摸事件，根据触摸位置判断是否自动滚动
     */
    private fun processAutoScroll(e: MotionEvent) {
        val y = e.y
        if (y in mTopRegionFrom..mTopRegionTo && y < mDownY) {
            mLastX = e.x
            mLastY = e.y
            val scrollDistanceFactor = (y - mTopRegionTo) / mHotspotHeight
            mScrollDistance = (mMaximumVelocity * scrollDistanceFactor).toInt()
            if (!mIsInTopHotspot) {
                mIsInTopHotspot = true
                startAutoScroll()
                mDownY = mTopRegionTo
            }
        } else if (mScrollAboveTopRegion && y < mTopRegionFrom && mIsInTopHotspot) {
            mLastX = e.x
            mLastY = mTopRegionFrom
            // 使用最大速度
            mScrollDistance = mMaximumVelocity * -1
            startAutoScroll()
        } else if (y in mBottomRegionFrom..mBottomRegionTo && y > mDownY) {
            mLastX = e.x
            mLastY = e.y
            val scrollDistanceFactor = (y - mBottomRegionFrom) / mHotspotHeight
            mScrollDistance = (mMaximumVelocity * scrollDistanceFactor).toInt()
            if (!mIsInBottomHotspot) {
                mIsInBottomHotspot = true
                startAutoScroll()
                mDownY = mBottomRegionFrom
            }
        } else if (mScrollBelowBottomRegion && y > mBottomRegionTo && mIsInBottomHotspot) {
            mLastX = e.x
            mLastY = mBottomRegionTo
            // 使用最大速度
            mScrollDistance = mMaximumVelocity
            startAutoScroll()
        } else {
            mIsInTopHotspot = false
            mIsInBottomHotspot = false
            mLastX = Float.MIN_VALUE
            mLastY = Float.MIN_VALUE
            stopAutoScroll()
        }
    }

    private fun startAutoScroll() {
        if (!mIsScrolling) {
            mIsScrolling = true
            mRecyclerView!!.removeCallbacks(mScrollRunnable)
            ViewCompat.postOnAnimation(mRecyclerView!!, mScrollRunnable)
        }
    }

    private fun stopAutoScroll() {
        if (mIsScrolling) {
            mIsScrolling = false
            mRecyclerView?.removeCallbacks(mScrollRunnable)
        }
    }

    private fun scrollBy(distance: Int) {
        val scrollDistance: Int =
            if (distance > 0) {
                min(distance, mMaximumVelocity)
            } else {
                max(distance, -mMaximumVelocity)
            }
        mRecyclerView!!.scrollBy(0, scrollDistance)
        if (mLastX != Float.MIN_VALUE && mLastY != Float.MIN_VALUE) {
            updateSelectedRange(mRecyclerView!!, mLastX, mLastY)
        }
    }

    private fun dp2px(dpVal: Float): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dpVal, mDisplayMetrics
        ).toInt()
    }

    private val isRtl: Boolean
        get() = (TextUtils.getLayoutDirectionFromLocale(Locale.getDefault())
                == View.LAYOUT_DIRECTION_RTL)

    private fun isInSlideArea(e: MotionEvent): Boolean {
        val x = e.x
        return x > mSlideAreaLeft && x < mSlideAreaRight
    }

    private fun getItemPosition(rv: RecyclerView, e: MotionEvent): Int {
        return getItemPosition(rv, e.x, e.y)
    }

    private fun getItemPosition(rv: RecyclerView, x: Float, y: Float): Int {
        val v = rv.findChildViewUnder(x, y)
        if (v == null) {
            val layoutManager = rv.layoutManager
            if (layoutManager is GridLayoutManager) {
                val lastVisibleItemPosition = layoutManager.findLastVisibleItemPosition()
                val lastItemPosition = layoutManager.getItemCount() - 1
                if (lastItemPosition == lastVisibleItemPosition) {
                    return lastItemPosition
                }
            }
            return RecyclerView.NO_POSITION
        }
        return rv.getChildAdapterPosition(v)
    }

    /**
     * 边缘类型，指定从视图边界向内延伸的触发区域。
     */
    enum class EdgeType {
        /**
         * 滚动触发后，移出视图边界将停止滚动。
         */
        INSIDE,

        /**
         * 滚动触发后，移出视图边界仍继续滚动。
         */
        INSIDE_EXTEND
    }

    /**
     * 此类定义 DragSelectTouchHelper 与应用之间的回调契约，可在
     * 选择开始、结束及状态变化时更新适配器。
     */
    abstract class Callback {
        /**
         * 修改条目选择状态时调用。
         *
         * @param position   需要更新选择状态的条目位置。
         * @param isSelected true 表示选中该位置的条目，false 表示取消选中。
         * @return 是否成功设置新状态。
         */
        abstract fun onSelectChange(position: Int, isSelected: Boolean): Boolean

        /**
         * 选择开始时调用。
         *
         * @param start 首个选中条目的位置。
         */
        open fun onSelectStart(start: Int) {}

        /**
         * 选择结束时调用。
         *
         * @param end 最后选中条目的位置。
         */
        open fun onSelectEnd(end: Int) {}
    }

    /**
     * 提供六种选择模式 [Mode] 的高级回调。
     *
     *
     * 注意：条目的选择状态可能被重复设置，为提高效率，
     * 请在 Adapter 中处理重复设置的情况
     */
    abstract class AdvanceCallback<T> : Callback {
        private var mMode: Mode? = null
        private var mOriginalSelection: MutableSet<T> = mutableSetOf()
        private var mFirstWasSelected = false

        /**
         * 使用默认的 [Mode.SelectAndReverse] 模式创建高级回调。
         *
         * @see Mode
         */
        constructor() {
            setMode(Mode.SelectAndReverse)
        }

        /**
         * 使用指定选择模式创建高级回调。
         *
         * @param mode 初始选择模式
         * @see Mode
         */
        constructor(mode: Mode?) {
            setMode(mode)
        }

        /**
         * 设置选择模式。
         *
         * @param mode 选择模式的类型。
         * @see Mode
         */
        fun setMode(mode: Mode?) {
            mMode = mode
        }

        override fun onSelectStart(start: Int) {
            mOriginalSelection.clear()
            val selected = currentSelectedId()
            if (selected != null) {
                mOriginalSelection.addAll(selected)
            }
            mFirstWasSelected = mOriginalSelection.contains(getItemId(start))
        }

        override fun onSelectEnd(end: Int) {
            mOriginalSelection.clear()
        }

        override fun onSelectChange(position: Int, isSelected: Boolean): Boolean {
            return when (mMode) {
                Mode.SelectAndKeep -> {
                    updateSelectState(position, true)
                }
                Mode.SelectAndReverse -> {
                    updateSelectState(position, isSelected)
                }
                Mode.SelectAndUndo -> {
                    if (isSelected) {
                        updateSelectState(position, true)
                    } else {
                        updateSelectState(
                            position,
                            mOriginalSelection.contains(getItemId(position))
                        )
                    }
                }
                Mode.ToggleAndKeep -> {
                    updateSelectState(position, !mFirstWasSelected)
                }
                Mode.ToggleAndReverse -> {
                    if (isSelected) {
                        updateSelectState(position, !mFirstWasSelected)
                    } else {
                        updateSelectState(position, mFirstWasSelected)
                    }
                }
                Mode.ToggleAndUndo -> {
                    if (isSelected) {
                        updateSelectState(position, !mFirstWasSelected)
                    } else {
                        updateSelectState(
                            position,
                            mOriginalSelection.contains(getItemId(position))
                        )
                    }
                }
                else ->                     // SelectAndReverse 模式
                    updateSelectState(position, isSelected)
            }
        }

        /**
         * 开始选择首个条目时获取当前已选条目。
         *
         * @return 当前已选条目的 ID 集合。
         */
        abstract fun currentSelectedId(): Set<T>?

        /**
         * 获取条目的 ID。
         *
         * @param position 待查询条目的位置。
         * @return 条目标识。
         */
        abstract fun getItemId(position: Int): T

        /**
         * 更新指定位置条目的选择状态。
         *
         * @param position   选择状态发生变化的条目位置。
         * @param isSelected true 表示选中该位置的条目，false 表示取消选中。
         * @return 是否成功设置状态。
         */
        abstract fun updateSelectState(position: Int, isSelected: Boolean): Boolean

        /**
         * 可用的选择模式
         */
        enum class Mode {
            /**
             * 选中首个条目，并将经过的条目设为选中状态，
             * 回退经过时保持该状态。
             */
            SelectAndKeep,

            /**
             * 选中首个条目，并将经过的条目设为选中状态，
             * 回退经过时设为相反状态。
             */
            SelectAndReverse,

            /**
             * 选中首个条目，并将经过的条目设为选中状态，
             * 回退经过时恢复原始状态。
             */
            SelectAndUndo,

            /**
             * 切换首个条目的选择状态，并将经过的条目设为同一状态，
             * 回退经过时保持该状态。
             */
            ToggleAndKeep,

            /**
             * 切换首个条目的选择状态，并将经过的条目设为同一状态，
             * 回退经过时设为相反状态。
             */
            ToggleAndReverse,

            /**
             * 切换首个条目的选择状态，并将经过的条目设为同一状态，
             * 回退经过时恢复原始状态。
             */
            ToggleAndUndo
        }
    }

    private object Logger {
        private val DEBUG = BuildConfig.DEBUG
        fun d(msg: String) {
            DebugLog.d(javaClass.name, msg)
        }

        fun e(msg: String) {
            DebugLog.e(javaClass.name, msg)
        }

        fun i(msg: String) {
            DebugLog.i(javaClass.name, msg)
        }

        fun logSelectStateChange(before: Int, after: Int) {
            i("Select state changed: " + stateName(before) + " --> " + stateName(after))
        }

        private fun stateName(state: Int): String {
            return when (state) {
                SELECT_STATE_NORMAL -> "NormalState"
                SELECT_STATE_SLIDE -> "SlideState"
                SELECT_STATE_DRAG_FROM_NORMAL -> "DragFromNormal"
                SELECT_STATE_DRAG_FROM_SLIDE -> "DragFromSlide"
                else -> "Unknown"
            }
        }
    }


}