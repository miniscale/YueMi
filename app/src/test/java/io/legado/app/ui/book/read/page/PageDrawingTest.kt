package io.legado.app.ui.book.read.page

import io.legado.app.ui.book.read.page.delegate.coversPage
import io.legado.app.ui.book.read.page.delegate.pageTurnStartX
import io.legado.app.ui.book.read.page.entities.PageDirection.NEXT
import io.legado.app.ui.book.read.page.entities.PageDirection.PREV
import io.legado.app.ui.book.read.page.entities.outsideTextViewport
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageDrawingTest {
    @Test
    fun `两页逐像素滚动不丢可见行和外扩装饰`() {
        var skipped = 0
        for (offset in 0..2190) {
            for (row in 0 until 60) {
                val top = row * 73f - offset
                val bottom = top + 66f
                if (outsideTextViewport(top, bottom, 0f, 2190f, 30)) {
                    assertTrue(bottom + 30 < 0 || top - 30 > 2190)
                    skipped++
                }
                if (bottom + 90 >= 0 && top - 90 <= 2190) {
                    assertFalse(outsideTextViewport(top, bottom, 0f, 2190f, 90))
                }
            }
        }
        println("skipped=$skipped total=${2191 * 60}")
        assertTrue(skipped > 2191 * 25)
    }

    @Test
    fun `点击翻页起点与整数滚动器对齐且覆盖回翻始终保留底图`() {
        val width = 1133
        val start = pageTurnStartX(width)
        assertTrue(start == 1019f)
        for (x in 0..width) {
            val offset = (start.toInt() - x) - start
            assertTrue(coversPage(NEXT, offset, width, false))
            assertTrue(coversPage(NEXT, offset, width, true))
            if (x > 0) assertTrue(coversPage(PREV, x.toFloat(), width, true))
            assertFalse(coversPage(PREV, x.toFloat(), width, false))
        }
    }

    @Test
    fun `只有正向整像素拼接的双页动画可省底图`() {
        assertTrue(coversPage(NEXT, -50f, 100, false))
        assertTrue(coversPage(PREV, 50f, 100, true))
        assertFalse(coversPage(PREV, 50f, 100, false))
        assertFalse(coversPage(PREV, 0f, 100, true))
        assertFalse(coversPage(NEXT, 1f, 100, true))
        assertFalse(coversPage(NEXT, -101f, 100, true))
        assertFalse(coversPage(NEXT, -30.5f, 100, false))
    }

    @Test
    fun `屏外行保留装饰余量且重新进入视口后可绘制`() {
        fun outside(y: Float) = outsideTextViewport(y, y + 40, 0f, 800f, 30)
        assertTrue(outside(-100f))
        assertFalse(outside(-55f))
        assertFalse(outside(-39.5f))
        assertFalse(outside(799.5f))
        assertFalse(outside(822f))
        assertTrue(outside(900f))
    }
}
