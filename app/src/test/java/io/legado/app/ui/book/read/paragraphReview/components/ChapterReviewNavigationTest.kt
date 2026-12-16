package io.legado.app.ui.book.read.paragraphReview.components

import io.legado.app.model.ChapterReviewEntry
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ChapterReviewNavigationTest {
    private fun entry(id: String, count: Long? = null) = ChapterReviewEntry(
        id = id, src = "bubble:$id", click = "showBrowser($id)", count = count, excerpt = "摘要$id",
    )

    @Test
    fun `热门按评论数降序_同数及未知保留排版顺序且零在未知之前`() = runTest {
        val entries = listOf(
            entry("-1"), entry("9", 5), entry("2", 0), entry("8", 5), entry("-10"),
            entry("0", Long.MAX_VALUE),
        )
        val state = ChapterReviewNavigationUiState(entries, "2", busy = false)
        assertTrue(state.hasCounts)
        assertEquals(listOf("0", "9", "8", "2", "-1", "-10"), state.overview.map { it.id })
        assertEquals(listOf("-1", "9", "2", "8", "-10", "0"), entries.map { it.id })
        assertSame(entries[1], state.previous)
        assertSame(entries[3], state.next)
    }

    @Test
    fun `全部缺计数_按原顺序总览且标题和本章说不互换`() = runTest {
        val entries = listOf(entry("-1"), entry("53"), entry("0"))
        val first = ChapterReviewNavigationUiState(entries, "-1", busy = false)
        assertFalse(first.hasCounts)
        assertEquals(entries, first.overview)
        assertNull(first.previous)
        assertSame(entries[1], first.next)
        val last = ChapterReviewNavigationUiState(entries, "0", busy = false)
        assertSame(entries[1], last.previous)
        assertNull(last.next)
    }

    @Test
    fun `当前段不在排版列表_不猜相邻段仍可浏览`() = runTest {
        val state = ChapterReviewNavigationUiState(listOf(entry("4", 0)), "7", busy = false)
        assertTrue(state.hasCounts)
        assertTrue(state.canBrowse)
        assertNull(state.previous)
        assertNull(state.next)
    }

    @Test
    fun `切换中或空列表_不能浏览和切段`() = runTest {
        val entries = listOf(entry("-1"), entry("5"), entry("0"))
        for (state in listOf(
            ChapterReviewNavigationUiState(entries, "5", busy = true),
            ChapterReviewNavigationUiState(emptyList(), "5", busy = false),
        )) {
            assertFalse(state.canBrowse)
            assertNull(state.previous)
            assertNull(state.next)
        }
    }

    @Test
    fun `连续浏览与热门总览可以独立隐藏`() = runTest {
        val entries = listOf(entry("1", 2), entry("2", 1), entry("3", 0))
        val hideContinuous = ChapterReviewNavigationUiState(
            entries, "2", busy = false, showContinuousNavigation = false,
        )
        assertFalse(hideContinuous.showPrevious)
        assertFalse(hideContinuous.showNext)
        assertTrue(hideContinuous.showOverview)
        assertTrue(hideContinuous.hasNavigation)

        val hideOverview = ChapterReviewNavigationUiState(
            entries, "2", busy = false, showChapterOverview = false,
        )
        assertTrue(hideOverview.showPrevious)
        assertTrue(hideOverview.showNext)
        assertFalse(hideOverview.showOverview)
        assertTrue(hideOverview.hasNavigation)

        val hideBoth = ChapterReviewNavigationUiState(
            entries, "2", busy = false,
            showContinuousNavigation = false, showChapterOverview = false,
        )
        assertFalse(hideBoth.hasNavigation)
    }
}
