package io.legado.app.ui.widget.text

import android.content.Context
import android.text.Layout
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.view.ViewParent
import android.widget.OverScroller
import android.widget.TextView
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import io.mockk.verifySequence
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class TextScrollDelegateTest {
    private val view = mockk<TextView>(relaxed = true)
    private val tracker = mockk<VelocityTracker>(relaxed = true)
    private val scroller = mockk<OverScroller>(relaxed = true)
    private lateinit var scroll: TextScrollDelegate

    @Before
    fun setUp() {
        val context = mockk<Context>()
        val config = mockk<ViewConfiguration> {
            every { scaledTouchSlop } returns 8
            every { scaledMinimumFlingVelocity } returns 50
            every { scaledMaximumFlingVelocity } returns 8000
        }
        mockkStatic(ViewConfiguration::class, VelocityTracker::class)
        every { ViewConfiguration.get(context) } returns config
        every { VelocityTracker.obtain() } returns tracker
        every { view.lineCount } returns 1
        every { view.maxLines } returns 1
        scroll = TextScrollDelegate(view, context, scroller)
    }

    @After
    fun tearDown() = unmockkStatic(ViewConfiguration::class, VelocityTracker::class)

    @Test
    fun `only overflowing text retains gestures and crossing either edge releases the parent`() {
        val parent = mockk<ViewParent>(relaxed = true)
        every { view.parent } returns parent
        val layout = mockk<Layout> { every { height } returns 100 }
        every { view.layout } returns layout
        every { view.scrollY } returns 40
        scroll.updateBounds()
        scroll.afterTouch()
        every { view.lineCount } returns 2
        for (distance in listOf(-40f, -40.1f, 60f, 60.1f)) {
            scroll.onGestureScroll(distance)
            scroll.afterTouch()
        }
        verifySequence {
            parent.requestDisallowInterceptTouchEvent(true)
            parent.requestDisallowInterceptTouchEvent(false)
            parent.requestDisallowInterceptTouchEvent(true)
            parent.requestDisallowInterceptTouchEvent(false)
        }
    }

    @Test
    fun `drag starts only past rounded touch slop and cancel never flings`() {
        touch(MotionEvent.ACTION_DOWN, 20f)
        touch(MotionEvent.ACTION_MOVE, 11.5f)
        verify(exactly = 0) { scroller.abortAnimation() }
        touch(MotionEvent.ACTION_MOVE, 11.4f)
        verify(exactly = 1) { scroller.abortAnimation() }
        touch(MotionEvent.ACTION_CANCEL)
        verify(exactly = 1) { tracker.clear() }
        verify(exactly = 0) { tracker.computeCurrentVelocity(any(), any()) }
        verify(exactly = 0) { view.postOnAnimation(any()) }
    }

    @Test
    fun `velocity uses strict threshold and inverted truncated speed even without overflow`() {
        every { tracker.yVelocity } returnsMany listOf(50f, -50.9f)
        touch(MotionEvent.ACTION_DOWN)
        touch(MotionEvent.ACTION_UP)
        verify(exactly = 0) { view.postOnAnimation(any()) }
        touch(MotionEvent.ACTION_DOWN)
        touch(MotionEvent.ACTION_UP)
        verify(exactly = 2) { tracker.computeCurrentVelocity(1000, 8000f) }
        verify(exactly = 2) { tracker.clear() }
        verify { scroller.fling(0, 0, 0, 50, Int.MIN_VALUE, Int.MAX_VALUE, Int.MIN_VALUE, Int.MAX_VALUE) }
        verify(exactly = 1) { view.postOnAnimation(scroll) }
        touch(MotionEvent.ACTION_DOWN)
        verify { scroller.abortAnimation() }
    }

    @Test
    fun `fling frames clamp incremental distance at both ends`() {
        val layout = mockk<Layout> { every { height } returns 180 }
        every { view.layout } returns layout
        every { view.totalPaddingTop } returns 12
        every { view.totalPaddingBottom } returns 8
        every { view.measuredHeight } returns 100
        scroll.updateBounds()
        assertEquals(100, scroll.maxOffset)
        every { tracker.yVelocity } returns -900f
        every { scroller.computeScrollOffset() } returnsMany listOf(true, true, false)
        every { scroller.currY } returnsMany listOf(20, 5)
        touch(MotionEvent.ACTION_DOWN)
        touch(MotionEvent.ACTION_UP)
        every { view.scrollY } returns 95
        scroll.run()
        verify { view.scrollBy(0, 5) }
        every { view.scrollY } returns 7
        scroll.run()
        verify { view.scrollBy(0, -7) }
        scroll.run()
        verify(exactly = 3) { view.postOnAnimation(scroll) }
        every { view.measuredHeight } returns 210
        scroll.updateBounds()
        assertEquals(-10, scroll.maxOffset)
        verify { view.scrollTo(0, 0) }
    }

    @Test
    fun `detach during scroll does not repost the frame and next gesture obtains a new tracker`() {
        val next = mockk<VelocityTracker>(relaxed = true)
        every { VelocityTracker.obtain() } returnsMany listOf(tracker, next)
        every { tracker.yVelocity } returns 100f
        every { scroller.computeScrollOffset() } returns true
        every { scroller.currY } returns -10
        every { view.scrollY } returns 20
        every { view.scrollBy(0, -10) } answers { scroll.detach() }
        touch(MotionEvent.ACTION_DOWN)
        touch(MotionEvent.ACTION_UP)
        scroll.run()
        verify { scroller.abortAnimation() }
        verify(exactly = 1) { view.postOnAnimation(scroll) }
        verify(exactly = 1) { tracker.recycle() }
        touch(MotionEvent.ACTION_DOWN)
        verify { next.addMovement(any()) }
    }

    private fun touch(action: Int, y: Float = 0f) {
        val event = mockk<MotionEvent>()
        every { event.action } returns action
        every { event.y } returns y
        scroll.beforeDispatch(event)
    }
}
