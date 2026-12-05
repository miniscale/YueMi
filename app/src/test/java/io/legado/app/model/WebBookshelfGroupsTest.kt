package io.legado.app.model

import io.legado.app.constant.BookType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WebBookshelfGroupsTest {
    @Test
    fun `visible all group survives an empty shelf and empty other groups are omitted`() {
        val groups = listOf(group(-2), group(1), group(-1))
        val result = WebBookshelfGroups.select(groups, emptyList())
        assertEquals(listOf("-1"), result.map { it.groupId })
        assertTrue(result.single().bookUrls.isEmpty())
    }

    @Test
    fun `show flag and order apply to every group including all`() {
        val groups = listOf(group(2, order = 20), group(-1, show = false), group(1, order = -5))
        val books = listOf(book("both", group = 3))
        val result = WebBookshelfGroups.select(groups, books)
        assertEquals(listOf("1", "2"), result.map { it.groupId })
        assertEquals(listOf("name1", "name2"), result.map { it.groupName })
        assertEquals(listOf(-5, 20), result.map { it.order })
    }

    @Test
    fun `local ungrouped visibility requires text but members include local audio and video`() {
        val books = listOf(
            book("text", BookType.local or BookType.text),
            book("audio", BookType.local or BookType.audio),
            book("video", BookType.local or BookType.video),
        )
        val result = WebBookshelfGroups.select(listOf(group(-5), group(-2)), books)
        assertEquals(listOf("text", "audio", "video"), result.first().bookUrls)
        assertEquals(listOf("text", "audio", "video"), result.last().bookUrls)
        assertTrue(WebBookshelfGroups.select(listOf(group(-5)), books.drop(1)).isEmpty())
    }

    @Test
    fun `hidden user groups still exclude their books from both ungrouped groups`() {
        val groups = listOf(group(8, show = false), group(-4), group(-5))
        val books = listOf(book("hiddenNet", group = 8), book("hiddenLocal", BookType.local, 8),
            book("net"), book("local", BookType.local))
        val result = WebBookshelfGroups.select(groups, books)
        assertEquals(listOf("net"), result.first().bookUrls)
        assertEquals(listOf("local"), result.last().bookUrls)
    }

    @Test
    fun `all media error and custom group predicates match Android tabs`() {
        val groups = listOf(group(-1), group(-3), group(-6), group(-11), group(1L shl 60), group(-100), group(0))
        val books = listOf(book("net", BookType.text), book("audio", BookType.audio),
            book("video", BookType.video), book("error", BookType.text or BookType.updateError, 1L shl 60))
        val result = WebBookshelfGroups.select(groups, books)
        assertEquals(listOf("-1", "-3", "-6", "-11", (1L shl 60).toString()), result.map { it.groupId })
        assertEquals(books.map { it.bookUrl }, result[0].bookUrls)
        assertEquals(listOf("audio"), result[1].bookUrls)
        assertEquals(listOf("video"), result[2].bookUrls)
        assertEquals(listOf("error"), result[3].bookUrls)
        assertEquals(listOf("error"), result[4].bookUrls)
    }

    @Test
    fun `net ungrouped excludes media and local and ignores nonexistent group bits`() {
        val books = listOf(book("net", group = 16), book("audio", BookType.audio),
            book("video", BookType.video), book("local", BookType.local))
        assertEquals(listOf("net"), WebBookshelfGroups.select(listOf(group(-4)), books).single().bookUrls)
    }

    @Test
    fun `temporary reading books can make tabs visible but never appear in shelf members`() {
        val groups = listOf(group(-1), group(-2), group(-3), group(-6), group(-11), group(-4), group(-5), group(8))
        val books = listOf(
            book("temporaryNet", BookType.text or BookType.notShelf),
            book("temporaryLocal", BookType.local or BookType.notShelf),
            book("temporaryMedia", BookType.local or BookType.audio or BookType.video or BookType.updateError or BookType.notShelf, 8),
        )
        val result = WebBookshelfGroups.select(groups, books)
        assertEquals(groups.map { it.groupId.toString() }, result.map { it.groupId })
        assertTrue(result.all { it.bookUrls.isEmpty() })
    }

    private fun group(id: Long, order: Int = 0, show: Boolean = true) =
        WebBookshelfGroups.Group(id, "name$id", order, show)

    private fun book(url: String, type: Int = BookType.text, group: Long = 0) =
        WebBookshelfGroups.Book(url, type, group)
}
