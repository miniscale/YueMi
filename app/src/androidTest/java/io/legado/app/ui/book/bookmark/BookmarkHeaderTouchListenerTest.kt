package io.legado.app.ui.book.bookmark

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.util.Xml
import android.view.ContextThemeWrapper
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.R
import io.legado.app.data.entities.Bookmark
import io.legado.app.ui.widget.recycler.scroller.FastScrollRecyclerView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BookmarkHeaderTouchListenerTest {
    @Test
    fun collapsedHeadersStayCollapsedAfterRepeatedDragsAndExpandOnTap() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val fixture = HeaderList()
            assertTrue(fixture.adapter.collapseAll())
            fixture.layout()
            assertEquals(40, fixture.adapter.itemCount)
            val y = fixture.headerHeight / 2f
            repeat(3) {
                fixture.gesture(
                    MotionEvent.ACTION_DOWN to y,
                    MotionEvent.ACTION_MOVE to y + fixture.headerHeight * 4,
                    MotionEvent.ACTION_MOVE to y,
                    MotionEvent.ACTION_UP to y
                )
                fixture.recycler.stopScroll()
                fixture.layout()
                assertTrue(fixture.adapter.isAllCollapsed())
                assertEquals(40, fixture.adapter.itemCount)
            }
            // 来回拖动可能回到原位；另做单向拖动，明确验证滚动后的折叠状态。
            val dragStart = y + fixture.headerHeight * 6
            fixture.gesture(
                MotionEvent.ACTION_DOWN to dragStart,
                MotionEvent.ACTION_MOVE to dragStart - fixture.headerHeight * 2,
                MotionEvent.ACTION_MOVE to dragStart - fixture.headerHeight * 4,
                MotionEvent.ACTION_UP to dragStart - fixture.headerHeight * 4
            )
            fixture.recycler.stopScroll()
            fixture.layout()
            assertTrue(fixture.manager.findFirstVisibleItemPosition() > 0)
            assertTrue(fixture.adapter.isAllCollapsed())
            assertEquals(40, fixture.adapter.itemCount)
            assertTrue(fixture.headerClicks.isEmpty())
            assertTrue(fixture.bookmarkClicks.isEmpty())

            fixture.manager.scrollToPositionWithOffset(0, 0)
            fixture.layout()
            assertEquals(0, fixture.headerAt(y))
            fixture.tap(y)
            fixture.layout()
            assertEquals(listOf(0), fixture.headerClicks)
            assertFalse(fixture.adapter.isGroupCollapsed(0))
            assertTrue(fixture.adapter.isGroupCollapsed(3))
            assertEquals(42, fixture.adapter.itemCount)
            assertTrue(fixture.bookmarkClicks.isEmpty())
        }
    }

    @Test
    fun pushedStickyHeaderAndIncomingHeaderHitTheirOwnBooks() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val fixture = HeaderList()
            // 第一组的最后一行移到屏幕顶端，仅留下半个标题高的正文。
            val lastRow = fixture.manager.findViewByPosition(2)!!
            fixture.manager.scrollToPositionWithOffset(
                2, fixture.headerHeight / 2 - lastRow.height
            )
            fixture.layout()
            assertEquals(2, fixture.manager.findFirstVisibleItemPosition())
            val oldBottom = fixture.manager.findViewByPosition(2)!!.bottom
            assertTrue(oldBottom in 1 until fixture.headerHeight)
            val outgoingY = oldBottom / 2f
            val incomingY = oldBottom + fixture.headerHeight / 2f
            assertEquals(2, fixture.headerAt(outgoingY))
            assertEquals(3, fixture.headerAt(incomingY))

            fixture.tap(incomingY)
            fixture.layout()
            assertEquals(listOf(3), fixture.headerClicks)
            assertFalse(fixture.adapter.isGroupCollapsed(0))
            assertTrue(fixture.adapter.isGroupCollapsed(3))
            assertEquals(118, fixture.adapter.itemCount)
            assertEquals(2, fixture.headerAt(outgoingY))
            fixture.tap(outgoingY)
            fixture.layout()
            assertEquals(listOf(3, 2), fixture.headerClicks)
            assertTrue(fixture.adapter.isGroupCollapsed(0))
            assertTrue(fixture.adapter.isGroupCollapsed(1))
            assertEquals(116, fixture.adapter.itemCount)
            assertTrue(fixture.bookmarkClicks.isEmpty())
        }
    }

    @Test
    fun twoFingerHeaderTapDoesNotExpandCollapsedBook() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val fixture = HeaderList()
            fixture.adapter.collapseAll()
            fixture.layout()
            val y = fixture.headerHeight / 2f
            assertEquals(0, fixture.headerAt(y))
            fixture.twoFingerTap(y)
            fixture.layout()
            assertTrue(fixture.headerClicks.isEmpty())
            assertTrue(fixture.adapter.isAllCollapsed())
            assertEquals(40, fixture.adapter.itemCount)
            // 多指取消候选后，下一次正常点击仍然有效。
            fixture.tap(y)
            fixture.layout()
            assertEquals(listOf(0), fixture.headerClicks)
            assertEquals(42, fixture.adapter.itemCount)
        }
    }

    /** 只用内存数据，不启动业务 Activity，也不接触书签数据库。 */
    private class HeaderList {
        private val context = ContextThemeWrapper(
            ApplicationProvider.getApplicationContext<Context>(), R.style.AppTheme_Light
        )
        private val density = context.resources.displayMetrics.density
        private val width = (360 * density).toInt()
        private val height = (480 * density).toInt()
        val headerHeight = (32 * density).toInt()
        val recycler = context.resources.getLayout(R.layout.activity_all_bookmark).use { parser ->
            // 与生产页面一样传入 XML 属性，包含滚动条构造所需的布局宽高。
            while (parser.name != FastScrollRecyclerView::class.java.name) {
                check(parser.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT)
            }
            FastScrollRecyclerView(context, Xml.asAttributeSet(parser))
        }
        val manager = LinearLayoutManager(context)
        val headerClicks = mutableListOf<Int>()
        val bookmarkClicks = mutableListOf<Bookmark>()
        val adapter = BookmarkAdapter(context, object : BookmarkAdapter.Callback {
            override fun onItemClick(bookmark: Bookmark, position: Int) {
                bookmarkClicks.add(bookmark)
            }

            override fun onItemLongClick(bookmark: Bookmark, position: Int): Boolean {
                bookmarkClicks.add(bookmark)
                return true
            }
        })
        private val decoration = BookmarkDecoration(adapter)
        private val root = FrameLayout(context)
        private var nextDownTime = SystemClock.uptimeMillis()

        init {
            recycler.layoutManager = manager
            recycler.itemAnimator = null
            recycler.setFastScrollEnabled(true)
            recycler.isVerticalScrollBarEnabled = false
            recycler.addItemDecoration(decoration)
            recycler.adapter = adapter
            root.addView(recycler, FrameLayout.LayoutParams(width, height))
            recycler.addOnItemTouchListener(BookmarkHeaderTouchListener(
                recycler,
                { event -> decoration.getHeaderPositionForTouch(recycler, event) },
                { position ->
                    headerClicks.add(position)
                    adapter.toggleGroup(position)
                    recycler.invalidateItemDecorations()
                }
            ))
            adapter.setItemsWithCollapse((0 until 40).flatMap { book ->
                (0 until 3).map { chapter ->
                    Bookmark(
                        bookName = "Book $book", bookAuthor = "Author",
                        chapterIndex = chapter, chapterName = "Chapter $chapter",
                        bookText = "Text", content = "Note"
                    )
                }
            })
            layout()
        }

        fun layout() {
            root.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
            )
            root.layout(0, 0, width, height)
            // 同时走真实装饰器的普通标题与吸顶标题绘制路径。
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            try {
                recycler.draw(Canvas(bitmap))
            } finally {
                bitmap.recycle()
            }
        }

        fun headerAt(y: Float): Int {
            val event = MotionEvent.obtain(0, 0, MotionEvent.ACTION_UP, width / 2f, y, 0)
            return try {
                decoration.getHeaderPositionForTouch(recycler, event)
            } finally {
                event.recycle()
            }
        }

        fun tap(y: Float) = gesture(MotionEvent.ACTION_DOWN to y, MotionEvent.ACTION_UP to y)

        fun twoFingerTap(y: Float) {
            val start = nextDownTime
            nextDownTime += 1000
            val pointers = Array(2) { index ->
                MotionEvent.PointerProperties().apply {
                    id = index
                    toolType = MotionEvent.TOOL_TYPE_FINGER
                }
            }
            val coordinates = Array(2) { index ->
                MotionEvent.PointerCoords().apply {
                    x = width / 2f + index * 20 * density
                    this.y = y
                    pressure = 1f
                    size = 1f
                }
            }
            val actions = intArrayOf(
                MotionEvent.ACTION_DOWN,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                MotionEvent.ACTION_UP
            )
            actions.forEachIndexed { index, action ->
                val count = if (index == 1 || index == 2) 2 else 1
                val event = MotionEvent.obtain(
                    start, start + index * 16L, action, count, pointers, coordinates,
                    0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0
                )
                try {
                    recycler.dispatchTouchEvent(event)
                } finally {
                    event.recycle()
                }
            }
        }

        fun gesture(vararg points: Pair<Int, Float>) {
            val start = nextDownTime
            // 分开手势时间，避免连续用例意外进入系统双击分支。
            nextDownTime += 1000
            points.forEachIndexed { index, (action, y) ->
                val event = MotionEvent.obtain(start, start + index * 16L, action, width / 2f, y, 0)
                try {
                    recycler.dispatchTouchEvent(event)
                } finally {
                    event.recycle()
                }
            }
        }
    }

    @Test
    fun onlyTapsOnTheSameHeaderToggleIt() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val recycler = RecyclerView(ApplicationProvider.getApplicationContext())
            val clicks = mutableListOf<Int>()
            val listener = BookmarkHeaderTouchListener(recycler, { event ->
                if (event.y < 100f) 0 else 1
            }, { clicks.add(it) })
            fun gesture(vararg points: Pair<Int, Float>) {
                val start = SystemClock.uptimeMillis()
                points.forEachIndexed { index, (action, y) ->
                    val event = MotionEvent.obtain(start, start + index * 16L, action, 20f, y, 0)
                    listener.onInterceptTouchEvent(recycler, event)
                    event.recycle()
                }
            }
            gesture(MotionEvent.ACTION_DOWN to 20f, MotionEvent.ACTION_UP to 20f)
            assertEquals(listOf(0), clicks)
            // 滑动后回到同一标题抬手，仍然不能当成点击。
            gesture(MotionEvent.ACTION_DOWN to 20f, MotionEvent.ACTION_MOVE to 200f,
                MotionEvent.ACTION_UP to 20f)
            gesture(MotionEvent.ACTION_DOWN to 20f, MotionEvent.ACTION_CANCEL to 20f,
                MotionEvent.ACTION_UP to 20f)
            gesture(MotionEvent.ACTION_DOWN to 99f, MotionEvent.ACTION_UP to 101f)
            assertEquals(listOf(0), clicks)
            val start = SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(start, start, MotionEvent.ACTION_DOWN, 20f, 20f, 0)
            listener.onInterceptTouchEvent(recycler, down)
            listener.onRequestDisallowInterceptTouchEvent(true)
            val up = MotionEvent.obtain(start, start + 16, MotionEvent.ACTION_UP, 20f, 20f, 0)
            listener.onInterceptTouchEvent(recycler, up)
            down.recycle()
            up.recycle()
            assertEquals(listOf(0), clicks)
        }
    }
}
