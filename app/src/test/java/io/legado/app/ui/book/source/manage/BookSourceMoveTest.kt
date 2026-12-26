package io.legado.app.ui.book.source.manage

import io.legado.app.data.entities.BookSourcePart
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class BookSourceMoveTest {
    @Test
    fun `正序置顶和置底按屏幕次序连续编号`() = runTest {
        val sources = listOf(source("a", 2), source("b", 2), source("c", 7))
        assertMove(sources, ascending = true, toTop = true, expected = listOf(-4, -3, -2))
        assertMove(sources, ascending = true, toTop = false, expected = listOf(11, 12, 13))
    }

    @Test
    fun `逆序置顶和置底交换边界且不颠倒选中组`() = runTest {
        val sources = listOf(source("c", 7), source("b", 2), source("a", 2))
        assertMove(sources, ascending = false, toTop = true, expected = listOf(13, 12, 11))
        assertMove(sources, ascending = false, toTop = false, expected = listOf(-2, -3, -4))
    }

    @Test
    fun `单条与批量使用相同的正逆序边界`() = runTest {
        val sources = listOf(source("a", 2))
        assertMove(sources, ascending = true, toTop = true, expected = listOf(-2))
        assertMove(sources, ascending = true, toTop = false, expected = listOf(11))
        assertMove(sources, ascending = false, toTop = true, expected = listOf(11))
        assertMove(sources, ascending = false, toTop = false, expected = listOf(-2))
    }

    @Test
    fun `仅未按域名分组的手动排序允许单条和批量移动书源`() = runTest {
        for (sort in BookSourceSort.entries) {
            assertEquals(sort == BookSourceSort.Default, sort.allowsManualMove(groupByDomain = false))
            assertEquals(false, sort.allowsManualMove(groupByDomain = true))
        }
    }

    private fun source(url: String, order: Int) = BookSourcePart(bookSourceUrl = url, customOrder = order)

    private fun assertMove(
        sources: List<BookSourcePart>,
        ascending: Boolean,
        toTop: Boolean,
        expected: List<Int>,
    ) {
        val original = sources.map { it.customOrder }
        val moved = sourceEdgeOrders(sources, toTop, ascending, minOrder = { -1 }, maxOrder = { 10 })
        assertEquals(sources.map { it.bookSourceUrl }, moved.map { it.bookSourceUrl })
        assertEquals(expected, moved.map { it.customOrder })
        assertEquals(original, sources.map { it.customOrder })
    }
}
