package io.legado.app.ui.widget.recycler.scroller

import android.content.Context
import android.util.Xml
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FastScrollerPositionTest {
    @Test
    fun draggingToAnAlreadyVisibleItemRealignsItsOffset() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val context = ContextThemeWrapper(
                ApplicationProvider.getApplicationContext<Context>(), R.style.AppTheme_Light
            )
            val recycler = RecyclerView(context)
            val manager = LinearLayoutManager(context)
            recycler.layoutManager = manager
            recycler.itemAnimator = null
            recycler.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
                override fun getItemCount() = 20
                override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
                    object : RecyclerView.ViewHolder(View(context).apply {
                        layoutParams = RecyclerView.LayoutParams(300, 200)
                    }) {}
                override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) = Unit
            }
            fun layout() {
                recycler.measure(
                    View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(500, View.MeasureSpec.EXACTLY)
                )
                recycler.layout(0, 0, 300, 500)
            }
            layout()
            manager.scrollToPositionWithOffset(5, -100)
            layout()
            assertEquals(5, manager.findFirstVisibleItemPosition())
            assertEquals(100, manager.findViewByPosition(6)!!.top)

            val scroller = context.resources.getLayout(R.layout.activity_all_bookmark).use { parser ->
                while (parser.name != FastScrollRecyclerView::class.java.name) parser.next()
                FastScroller(context, Xml.asAttributeSet(parser))
            }
            scroller.attachRecyclerView(recycler)
            scroller.layout(0, 0, 100, 500)
            // 拖到 30% 时命中第 6 项；它已完整可见，但必须从 top=100 重定位到 0。
            val type = FastScroller::class.java
            type.getDeclaredMethod("setViewPositions", Float::class.javaPrimitiveType).apply {
                isAccessible = true
                invoke(scroller, 150f)
            }
            type.getDeclaredMethod("setRecyclerViewPosition", Float::class.javaPrimitiveType).apply {
                isAccessible = true
                invoke(scroller, 150f)
            }
            layout()
            assertEquals(0, manager.findViewByPosition(6)!!.top)
            scroller.detachRecyclerView()
        }
    }
}
