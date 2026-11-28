package io.legado.app.ui.book.bookmark

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.text.TextPaint
import android.view.MotionEvent
import android.view.View
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import io.legado.app.lib.theme.accentColor
import io.legado.app.lib.theme.backgroundColor
import io.legado.app.utils.dpToPx
import io.legado.app.utils.spToPx
import splitties.init.appCtx
import kotlin.math.min

/** 绘制书籍标题及吸顶标题，命中区域与绘制位置保持一致。 */
class BookmarkDecoration(private val adapter: BookmarkAdapter) : RecyclerView.ItemDecoration() {
    private val headerLeft = 16f.dpToPx()
    private val headerHeight = 32f.dpToPx()
    private val arrowSize = 10f.dpToPx()
    private val arrowPadding = 8f.dpToPx()
    private val headerPaint = Paint().apply { color = appCtx.backgroundColor }
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 16f.spToPx()
        color = appCtx.accentColor
    }
    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = appCtx.accentColor
        style = Paint.Style.FILL
    }
    private val textRect = Rect()
    private val arrowPath = Path()

    override fun onDraw(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
        for (i in 0 until parent.childCount) {
            val view = parent.getChildAt(i)
            val position = parent.getChildAdapterPosition(view)
            if (adapter.isItemHeader(position)) {
                drawHeader(c, parent, position, view.top - headerHeight)
            }
        }
    }

    private fun drawHeader(c: Canvas, parent: RecyclerView, position: Int, top: Float) {
        c.drawRect(0f, top, parent.width.toFloat(), top + headerHeight, headerPaint)
        val centerX = headerLeft + arrowSize / 2
        val centerY = top + headerHeight / 2
        arrowPath.reset()
        arrowPath.moveTo(centerX - arrowSize / 2, centerY - arrowSize / 2)
        if (adapter.isGroupCollapsed(position)) {
            arrowPath.lineTo(centerX + arrowSize / 2, centerY)
            arrowPath.lineTo(centerX - arrowSize / 2, centerY + arrowSize / 2)
        } else {
            arrowPath.lineTo(centerX + arrowSize / 2, centerY - arrowSize / 2)
            arrowPath.lineTo(centerX, centerY + arrowSize / 2)
        }
        arrowPath.close()
        c.drawPath(arrowPath, arrowPaint)
        val text = adapter.getHeaderText(position)
        textPaint.getTextBounds(text, 0, text.length, textRect)
        val textY = top + headerHeight / 2 + textRect.height() / 2 - textRect.bottom
        c.drawText(text, headerLeft + arrowSize + arrowPadding, textY, textPaint)
    }

    override fun onDrawOver(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
        val position = firstVisiblePosition(parent)
        if (position !in 0 until adapter.itemCount) return
        val top = stickyHeaderTop(parent, position) ?: return
        c.save()
        c.clipRect(0, parent.paddingTop, parent.width, parent.height - parent.paddingBottom)
        drawHeader(c, parent, position, top)
        c.restore()
    }

    override fun getItemOffsets(
        outRect: Rect,
        view: View,
        parent: RecyclerView,
        state: RecyclerView.State
    ) {
        val position = parent.getChildAdapterPosition(view)
        outRect.top = if (adapter.isItemHeader(position)) headerHeight.toInt() else 0
    }

    private fun firstVisiblePosition(parent: RecyclerView): Int =
        (parent.layoutManager as? LinearLayoutManager)?.findFirstVisibleItemPosition()
            ?: RecyclerView.NO_POSITION

    private fun stickyHeaderTop(parent: RecyclerView, position: Int): Float? {
        val view = parent.findViewHolderForAdapterPosition(position)?.itemView ?: return null
        return if (adapter.isItemHeader(position + 1)) {
            min(parent.paddingTop.toFloat(), view.bottom - headerHeight)
        } else {
            parent.paddingTop.toFloat()
        }
    }

    fun getHeaderPositionForTouch(rv: RecyclerView, e: MotionEvent): Int {
        if (e.x < 0 || e.x >= rv.width || e.y < rv.paddingTop ||
            e.y >= rv.height - rv.paddingBottom
        ) return RecyclerView.NO_POSITION
        val first = firstVisiblePosition(rv)
        if (first !in 0 until adapter.itemCount) return RecyclerView.NO_POSITION
        // 吸顶标题绘制在最上层，优先命中其真实可见范围。
        val stickyTop = stickyHeaderTop(rv, first)
        if (stickyTop != null && e.y >= stickyTop && e.y < stickyTop + headerHeight) return first
        for (i in 0 until rv.childCount) {
            val child = rv.getChildAt(i)
            val position = rv.getChildAdapterPosition(child)
            if (adapter.isItemHeader(position) &&
                e.y >= child.top - headerHeight && e.y < child.top
            ) return position
        }
        return RecyclerView.NO_POSITION
    }
}
