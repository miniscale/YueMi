package io.legado.app.ui.book.bookmark

import io.legado.app.data.entities.Bookmark
import org.junit.Assert.*
import org.junit.Test

class BookmarkGroupsTest {
    private fun mark(name: String, author: String = "作者", chapter: Int = 0) =
        Bookmark(bookName = name, bookAuthor = author, chapterIndex = chapter)

    @Test
    fun searchDoesNotConfuseHiddenCollapsedGroupsWithVisibleGroups() {
        val groups = BookmarkGroups()
        val a = mark("A")
        val b = mark("B")
        groups.setItems(listOf(a))
        assertTrue(groups.collapseAll())
        groups.setItems(listOf(b))
        assertFalse(groups.isAllCollapsed())
        assertTrue(groups.collapseAll())
        assertTrue(groups.isAllCollapsed())
        assertTrue(groups.expandAll())
        groups.setItems(listOf(a))
        assertTrue(groups.isAllCollapsed())
    }

    @Test
    fun collapsePreservesOneHeaderPerBookAndRestoresBookmarkOrder() {
        val groups = BookmarkGroups()
        val items = listOf(mark("A"), mark("A", chapter = 1), mark("B"))
        groups.setItems(items)
        assertTrue(groups.toggleGroup(1))
        assertEquals(listOf(items[0], items[2]), groups.visibleItems)
        assertTrue(groups.isHeader(1))
        assertTrue(groups.toggleGroup(0))
        assertEquals(items, groups.visibleItems)
        assertFalse(groups.isHeader(1))
        assertFalse(groups.isHeader(-1))
        assertFalse(groups.isHeader(3))
        assertFalse(groups.toggleGroup(-1))
    }

    @Test
    fun bookIdentityDoesNotCollideOnUnderscores() {
        val groups = BookmarkGroups()
        groups.setItems(listOf(mark("A_B", "C"), mark("A", "B_C")))
        groups.toggleGroup(0)
        assertTrue(groups.isCollapsed(0))
        assertFalse(groups.isCollapsed(1))
        assertFalse(groups.isAllCollapsed())
    }

    @Test
    fun largeGroupsKeepHeaderPositionsCorrectAcrossRepeatedChanges() {
        val groups = BookmarkGroups()
        val items = (0 until 200).flatMap { book ->
            (0 until 50).map { chapter -> mark("书$book", chapter = chapter) }
        }
        groups.setItems(items)
        assertEquals(10_000, groups.visibleItems.size)
        assertEquals("书199(作者)", groups.headerText(9_999))
        repeat(3) {
            assertTrue(groups.collapseAll())
            assertEquals(200, groups.visibleItems.size)
            assertTrue((0 until 200).all { groups.isHeader(it) })
            assertTrue(groups.toggleGroup(100))
            assertEquals(249, groups.visibleItems.size)
            assertTrue(groups.isHeader(100))
            assertFalse(groups.isHeader(149))
            assertTrue(groups.isHeader(150))
            assertEquals("书100(作者)", groups.headerText(149))
            assertTrue(groups.expandAll())
            assertEquals(items, groups.visibleItems)
        }
        groups.setItems(emptyList())
        assertTrue(groups.visibleItems.isEmpty())
        assertFalse(groups.isHeader(0))
        assertFalse(groups.isCollapsed(0))
        assertEquals("", groups.headerText(0))
        assertFalse(groups.isAllCollapsed())
    }

    @Test
    fun emptyDataIsNotAllCollapsedAndBulkChangesAreIdempotent() {
        val groups = BookmarkGroups()
        assertFalse(groups.isAllCollapsed())
        assertFalse(groups.collapseAll())
        groups.setItems(listOf(mark("A"), mark("B")))
        assertTrue(groups.collapseAll())
        assertFalse(groups.collapseAll())
        assertTrue(groups.expandAll())
        assertFalse(groups.expandAll())
    }
}
