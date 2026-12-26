package io.legado.app.ui.rss.source.manage

import io.legado.app.data.entities.RssSource
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class RssSourceMoveTest {
    private val selection = listOf(
        RssSource(sourceUrl = "a", customOrder = 2),
        RssSource(sourceUrl = "b", customOrder = 2),
        RssSource(sourceUrl = "c", customOrder = 8),
    )

    @Test
    fun `需登录或无分组返回乱序时按手动编号显示且逆序整表反转`() = runTest {
        val rows = listOf(selection[2], selection[0], selection[1])
        assertEquals(listOf("a", "b", "c"), rssManualOrder(rows, ascending = true).map { it.sourceUrl })
        assertEquals(listOf("c", "b", "a"), rssManualOrder(rows, ascending = false).map { it.sourceUrl })
        assertEquals(listOf("c", "a", "b"), rows.map { it.sourceUrl })
    }

    @Test
    fun `仅未按域名分组的手动排序允许移动订阅源`() = runTest {
        for (sort in RssSourceSort.entries) {
            assertEquals(sort == RssSourceSort.Default, sort.allowsManualMove(groupByDomain = false))
            assertEquals(false, sort.allowsManualMove(groupByDomain = true))
        }
    }

    @Test
    fun `逆序多选置顶置底使用全局边界并保留同序号项的显示顺序`() = runTest {
        val sources = selection.reversed()
        assertMove(sources, ascending = false, toTop = true, expected = listOf(25, 24, 23))
        assertMove(sources, ascending = false, toTop = false, expected = listOf(-7, -8, -9))
    }

    @Test
    fun `正序多选置顶置底不翻转选中组`() = runTest {
        assertMove(selection, ascending = true, toTop = true, expected = listOf(-9, -8, -7))
        assertMove(selection, ascending = true, toTop = false, expected = listOf(23, 24, 25))
    }

    @Test
    fun `单条移动保留原有换向行为`() = runTest {
        val sources = selection.take(1)
        assertMove(sources, ascending = true, toTop = true, expected = listOf(-7))
        assertMove(sources, ascending = true, toTop = false, expected = listOf(23))
        assertMove(sources, ascending = false, toTop = true, expected = listOf(23))
        assertMove(sources, ascending = false, toTop = false, expected = listOf(-7))
    }

    private fun assertMove(
        sources: List<RssSource>,
        ascending: Boolean,
        toTop: Boolean,
        expected: List<Int>,
    ) {
        val original = sources.map { it.customOrder }
        val moved = rssSourceEdgeOrders(sources, toTop, ascending, minOrder = { -6 }, maxOrder = { 22 })
        assertEquals(sources.map { it.sourceUrl }, moved.map { it.sourceUrl })
        assertEquals(expected, moved.map { it.customOrder })
        assertEquals(original, sources.map { it.customOrder })
    }
}
