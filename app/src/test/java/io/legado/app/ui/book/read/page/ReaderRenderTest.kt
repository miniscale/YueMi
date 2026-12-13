package io.legado.app.ui.book.read.page

import io.legado.app.help.config.ReaderInfoValues
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReaderRenderTest {
    @Test
    fun `同章翻页只更新使用页码的模板`() {
        val slots = listOf("{时间}", "{batteryIcon}", "{章节}", "{page}/{总页数}").map { ReaderInfoSlot(it) }
        fun updates(values: ReaderInfoValues) = slots.count { it.changedParts(values) != null }
        val first = ReaderInfoValues(time = "12:30", chapterTitle = "甲", battery = 60, page = "1")
        assertEquals(4, updates(first))
        assertEquals(1, updates(first.copy(page = "2")))
        assertEquals(0, updates(first.copy(page = "2")))
        assertEquals(1, updates(first.copy(page = "2", battery = 59)))
        assertEquals(2, updates(first.copy(page = "2", battery = 59, chapterTitle = "乙", time = "12:31")))
    }

    @Test
    fun `空结果首次绘制且电量图标跟踪实际电量`() {
        val values = ReaderInfoValues()
        val title = ReaderInfoSlot("{bookName}")
        assertEquals(emptyList<Any>(), title.changedParts(values))
        assertNull(title.changedParts(values.copy(time = "08:13")))
        val icon = ReaderInfoSlot("{电量图标数字}")
        assertEquals(false, icon.changedParts(values) == icon.changedParts(values.copy(battery = 50)))
    }

    @Test
    fun `低速等待整像素且保留余量`() {
        val clock = AutoReadClock()
        assertEquals(50L, clock.delayMillis(2400, 120))
        assertEquals(0, clock.advance(16, 2400, 120))
        assertEquals(34L, clock.delayMillis(2400, 120))
        assertEquals(1, clock.advance(44, 2400, 120))
        assertEquals(40L, clock.delayMillis(2400, 120))
        assertEquals(2, clock.advance(90, 2400, 120))
        clock.reset()
        assertEquals(50L, clock.delayMillis(2400, 120))
    }

    @Test
    fun `不同帧率和速度下累计位移一致`() {
        for (speed in listOf(1, 10, 60, 120)) {
            for (period in listOf(8L, 17L, 49L)) {
                val clock = AutoReadClock()
                var elapsed = 0L
                var pixels = 0
                while (elapsed < speed * 1000L) {
                    val step = minOf(period, speed * 1000L - elapsed)
                    pixels += clock.advance(step, 2453, speed)
                    elapsed += step
                    assertEquals((elapsed * 2453 / (speed * 1000)).toInt(), pixels)
                }
            }
        }
    }

    @Test
    fun `切换速度不吞掉已累计的半像素`() {
        val clock = AutoReadClock()
        assertEquals(0, clock.advance(25, 2400, 120))
        assertEquals(13L, clock.delayMillis(2400, 60))
        assertEquals(1, clock.advance(13, 2400, 60))
        assertEquals(0, clock.advance(500, 0, 60))
    }
}
