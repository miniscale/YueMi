package io.legado.app.ui.book.source.manage

import io.legado.app.data.entities.BookSource
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class BookSourceExportTest {
    @Test
    fun `空选择不查询也不把空列表当全选`() = runTest {
        for (count in listOf(0, 10)) {
            val result = loadBookSourcesForExport(
                emptyList(), count,
                loadAll = { error("不应查询全部书源") },
                loadBatch = { error("不应查询选中书源") },
            )
            assertEquals(emptyList<BookSource>(), result)
        }
    }

    @Test
    fun `少量选择只查一次并按屏幕顺序保留完整规则和跳过缺失项`() = runTest {
        val selection = listOf("b", "missing", "a")
        val a = BookSource("a", searchUrl = "search")
        val b = BookSource("b", mainJs = "script")
        val queries = mutableListOf<List<String>>()
        val result = loadBookSourcesForExport(
            selection, 100,
            loadAll = { error("部分选择不应查询全部书源") },
            loadBatch = { urls ->
                queries.add(urls)
                listOf(a, b)
            },
        )
        assertEquals(listOf(selection), queries)
        assertEquals(2, result.size)
        assertSame(b, result[0])
        assertSame(a, result[1])
    }

    @Test
    fun `接近全选也只按选中地址分批查询并跨批保持顺序`() = runTest {
        val selection = List(65) { "source-$it" }
        val queries = mutableListOf<List<String>>()
        val result = loadBookSourcesForExport(
            selection, 66,
            loadAll = { error("部分选择不应查询全部书源") },
            loadBatch = { urls ->
                queries.add(urls)
                urls.reversed().map { BookSource(it) }
            },
        )
        assertEquals(selection.chunked(32), queries)
        assertEquals(selection, result.map { it.bookSourceUrl })
    }

    @Test
    fun `非空全选沿用原筛选查询及其排序`() = runTest {
        val filtered = listOf(BookSource("b"), BookSource("a"))
        val result = loadBookSourcesForExport(
            listOf("a", "b"), 2,
            loadAll = { filtered },
            loadBatch = { error("全选不应查询分批地址") },
        )
        assertSame(filtered, result)
    }
}
