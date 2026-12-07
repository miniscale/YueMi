package io.legado.app.ui.widget.recycler.scroller

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.os.Handler
import android.view.MotionEvent
import android.view.View
import android.view.ViewPropertyAnimator
import android.widget.ImageView
import io.mockk.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** 在 JVM 中执行真实触摸入口，模拟淡出取消的回调顺序，避免依赖设备动画时钟。 */
class FastScrollerTouchRegressionTest {
    private lateinit var scroller: FastScroller
    private val scrollbar = mockk<View>(relaxed = true)
    private val handle = mockk<ImageView>(relaxed = true)
    private val animator = mockk<ViewPropertyAnimator>(relaxed = true)
    private val handler = mockk<Handler>(relaxed = true)
    private var visibility = View.VISIBLE
    private var listener: Animator.AnimatorListener? = null

    @Before
    fun setup() {
        val unsafeClass = Class.forName("sun.misc.Unsafe")
        val unsafe = unsafeClass.getDeclaredField("theUnsafe").apply {
            isAccessible = true
        }.get(null)
        val raw = unsafeClass.getMethod("allocateInstance", Class::class.java)
            .invoke(unsafe, FastScroller::class.java) as FastScroller
        scroller = spyk(raw, recordPrivateCalls = true)
        setField("mScrollbar", scrollbar)
        setField("mHandleView", handle)
        setField("mBubbleView", mockk<android.widget.TextView>(relaxed = true))
        setField("mScrollbarAnimator", animator)
        setField("mScrollbarHider", Runnable {})
        every { scroller.handler } returns handler
        every { scroller.requestDisallowInterceptTouchEvent(any()) } returns Unit
        var selected = false
        every { handle.isSelected } answers { selected }
        every { scroller["setHandleSelected"](any<Boolean>()) } answers {
            selected = firstArg()
        }
        every { scroller["setViewPositions"](any<Float>()) } returns Unit
        every { scroller["setRecyclerViewPosition"](any<Float>()) } returns Unit
        every { scrollbar.visibility } answers { visibility }
        every { scrollbar.visibility = View.VISIBLE } answers { visibility = View.VISIBLE }
        every { scrollbar.visibility = View.INVISIBLE } answers { visibility = View.INVISIBLE }
        every { scrollbar.visibility = View.GONE } answers { visibility = View.GONE }
        every { scrollbar.x } returns 80f
        every { scrollbar.width } returns 32
        every { handle.x } returns 7f
        every { handle.paddingStart } returns 6
        listener = object : AnimatorListenerAdapter() {
            override fun onAnimationCancel(animation: Animator) { visibility = View.INVISIBLE }
            override fun onAnimationEnd(animation: Animator) { visibility = View.INVISIBLE }
        }
        every { animator.setListener(any()) } answers {
            listener = firstArg()
            animator
        }
        every { animator.cancel() } answers {
            val animation = mockk<Animator>()
            listener?.onAnimationCancel(animation)
            listener?.onAnimationEnd(animation)
        }
    }

    @After
    fun cleanup() = unmockkAll()

    @Test
    fun `press during fade keeps scrollbar visible and restores opacity`() {
        assertTrue(scroller.onTouchEvent(down(90f)))
        assertEquals(View.VISIBLE, visibility)
        verify { scrollbar.alpha = 1f }
        verify { scrollbar.translationX = 0f }
        verify { scroller["setRecyclerViewPosition"](240f) }
    }

    @Test
    fun `bubble area does not start scrollbar drag`() {
        assertFalse(scroller.onTouchEvent(down(40f)))
        verify(exactly = 0) { scroller["setHandleSelected"](true) }
    }

    @Test
    fun `area beyond scrollbar does not start drag`() {
        assertFalse(scroller.onTouchEvent(down(120f)))
        verify(exactly = 0) { scroller["setHandleSelected"](true) }
    }

    @Test
    fun `whole scrollbar rail accepts press including inner padding`() {
        assertTrue(scroller.onTouchEvent(down(80f)))
        verify { scroller["setHandleSelected"](true) }
    }

    @Test
    fun `hidden scrollbar does not consume list touches`() {
        visibility = View.INVISIBLE
        assertFalse(scroller.onTouchEvent(down(90f)))
        verify(exactly = 0) { scroller["setHandleSelected"](true) }
    }

    @Test
    fun `persistent scrollbar is hidden when content fits viewport`() {
        val recyclerView = mockk<androidx.recyclerview.widget.RecyclerView>(relaxed = true)
        setField("mRecyclerView", recyclerView)
        scroller.setFadeScrollbar(false)
        assertEquals(View.INVISIBLE, visibility)
    }

    @Test
    fun `hiding scrollbar does not expand a disabled bubble`() {
        val bubble = mockk<android.widget.TextView>(relaxed = true)
        every { bubble.visibility } returns View.GONE
        setField("mBubbleView", bubble)
        scroller.setFadeScrollbar(false)
        verify(exactly = 0) { bubble.visibility = View.INVISIBLE }
    }

    @Test
    fun `persistent scrollbar stays available at either scroll endpoint`() {
        val recyclerView = mockk<androidx.recyclerview.widget.RecyclerView>(relaxed = true)
        setField("mRecyclerView", recyclerView)
        every { recyclerView.canScrollVertically(1) } returns true
        scroller.setFadeScrollbar(false)
        assertEquals(View.VISIBLE, visibility)
        every { recyclerView.canScrollVertically(1) } returns false
        every { recyclerView.canScrollVertically(-1) } returns true
        scroller.setFadeScrollbar(false)
        assertEquals(View.VISIBLE, visibility)
    }

    @Test
    fun `persistent scrollbar follows content becoming short then long`() {
        val recyclerView = mockk<androidx.recyclerview.widget.RecyclerView>(relaxed = true)
        setField("mRecyclerView", recyclerView)
        setField("mBubbleView", mockk<android.widget.TextView>(relaxed = true))
        every { recyclerView.canScrollVertically(1) } returns true
        scroller.setFadeScrollbar(false)
        every { recyclerView.canScrollVertically(1) } returns false
        refreshVisibility()
        assertEquals(View.INVISIBLE, visibility)
        every { recyclerView.canScrollVertically(1) } returns true
        refreshVisibility()
        assertEquals(View.VISIBLE, visibility)
    }

    @Test
    fun `content becoming short ends drag and rejects remaining gesture events`() {
        val recyclerView = mockk<androidx.recyclerview.widget.RecyclerView>(relaxed = true)
        setField("mRecyclerView", recyclerView)
        assertTrue(scroller.onTouchEvent(down(90f)))
        refreshVisibility()
        assertEquals(View.INVISIBLE, visibility)
        verify(exactly = 1) { scroller.requestDisallowInterceptTouchEvent(false) }
        val move = mockk<MotionEvent> { every { action } returns MotionEvent.ACTION_MOVE }
        val up = mockk<MotionEvent> { every { action } returns MotionEvent.ACTION_UP }
        assertFalse(scroller.onTouchEvent(move))
        assertFalse(scroller.onTouchEvent(up))
    }

    @Test
    fun `fade mode does not reveal scrollbar on layout refresh`() {
        val recyclerView = mockk<androidx.recyclerview.widget.RecyclerView>(relaxed = true)
        setField("mRecyclerView", recyclerView)
        every { recyclerView.canScrollVertically(1) } returns true
        scroller.setFadeScrollbar(true)
        refreshVisibility()
        assertEquals(View.INVISIBLE, visibility)
    }

    private fun down(x: Float) = mockk<MotionEvent> {
        every { action } returns MotionEvent.ACTION_DOWN
        every { getX() } returns x
        every { y } returns 240f
    }

    private fun refreshVisibility() {
        FastScroller::class.java.getDeclaredMethod("updateScrollbarVisibility").apply {
            isAccessible = true
        }.invoke(scroller)
    }

    private fun setField(name: String, value: Any) {
        FastScroller::class.java.getDeclaredField(name).apply { isAccessible = true }
            .set(scroller, value)
    }
}
