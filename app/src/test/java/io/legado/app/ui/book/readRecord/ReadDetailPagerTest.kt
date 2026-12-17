package io.legado.app.ui.book.readRecord

import io.legado.app.domain.model.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ReadDetailPagerTest {
    @Test
    fun `万条记录首屏只读一页且日期头使用完整统计`() = runTest {
        val all = (10_000 downTo 1).map { row(it) }
        val requests = mutableListOf<Int>()
        val pager = ReadDetailPager(backgroundScope, 50, { _, cursor, limit ->
            requests += limit
            val start = cursor?.let { c -> all.indexOfFirst { it.cursor == c } + 1 } ?: 0
            ReadDetailPage(all.drop(start).take(limit), mapOf("2026-12-17" to 50_005_000L))
        })
        pager.refresh(ReadDetailQuery("", null))
        runCurrent()
        assertEquals(listOf(50), requests)
        assertEquals(50, pager.state.value.rows.size)
        assertEquals(50_005_000L, pager.state.value.dayTotals["2026-12-17"])
        pager.loadMore()
        pager.loadMore()
        runCurrent()
        assertEquals(listOf(50, 50), requests)
        assertEquals(100, pager.state.value.rows.size)
    }

    @Test
    fun `筛选切换和同查询失效拒绝不合作旧页`() = runTest {
        val release = CompletableDeferred<Unit>()
        var version = 0
        val pager = ReadDetailPager(backgroundScope, 1, { query, cursor, _ ->
            if (cursor != null) withContext(NonCancellable) { release.await() }
            ReadDetailPage(listOf(row(if (query.query == "new") 9 else 3 + version)), emptyMap())
        })
        val old = ReadDetailQuery("old", null)
        pager.refresh(old)
        runCurrent()
        pager.loadMore()
        runCurrent()
        version = 1
        pager.refresh(old)
        runCurrent()
        assertEquals(4L, pager.state.value.rows.single().readTime)
        pager.refresh(ReadDetailQuery("new", "2026-12-17"))
        runCurrent()
        release.complete(Unit)
        runCurrent()
        assertEquals(listOf(9L), pager.state.value.rows.map { it.readTime })
        assertFalse(pager.state.value.loading)
    }

    @Test
    fun `首屏和追加失败均可重试且保留游标`() = runTest {
        var fail = true
        val cursors = mutableListOf<ReadDetailCursor?>()
        val pager = ReadDetailPager(backgroundScope, 1, { _, cursor, _ ->
            cursors += cursor
            if (fail) error("database failure")
            ReadDetailPage(if (cursor == null) listOf(row(2)) else listOf(row(1)), emptyMap())
        })
        pager.refresh(ReadDetailQuery("", null))
        runCurrent()
        assertNotNull(pager.state.value.error)
        fail = false
        pager.retry()
        runCurrent()
        fail = true
        pager.loadMore()
        runCurrent()
        assertEquals(listOf(2L), pager.state.value.rows.map { it.readTime })
        fail = false
        pager.retry()
        runCurrent()
        assertEquals(listOf(2L, 1L), pager.state.value.rows.map { it.readTime })
        assertEquals(cursors[2], cursors[3])
        assertNull(pager.state.value.error)
    }

    @Test
    fun `主键去重且空短整页均能到达末尾`() = runTest {
        val pager = ReadDetailPager(backgroundScope, 2, { _, cursor, _ ->
            ReadDetailPage(if (cursor == null) listOf(row(2), row(1)) else emptyList(), emptyMap())
        })
        pager.refresh(ReadDetailQuery("", null))
        runCurrent()
        assertTrue(pager.state.value.hasMore)
        pager.loadMore()
        runCurrent()
        assertFalse(pager.state.value.hasMore)
        val duplicates = ReadDetailPager(backgroundScope, 2, { _, _, _ ->
            ReadDetailPage(listOf(row(1), row(1)), emptyMap())
        })
        duplicates.refresh(ReadDetailQuery("", null))
        runCurrent()
        assertEquals(1, duplicates.state.value.rows.size)
        val short = ReadDetailPager(backgroundScope, 2, { _, _, _ -> ReadDetailPage(listOf(row(1)), emptyMap()) })
        short.refresh(ReadDetailQuery("", null))
        runCurrent()
        assertFalse(short.state.value.hasMore)
    }

    private fun row(id: Int) = ReadDetailRow("device", "book-$id", "author", "2026-12-17", id.toLong())
}
