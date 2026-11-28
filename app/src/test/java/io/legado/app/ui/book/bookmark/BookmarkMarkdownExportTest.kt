package io.legado.app.ui.book.bookmark

import io.legado.app.data.entities.Bookmark
import io.legado.app.data.repository.writeBookmarksMarkdown
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream

class BookmarkMarkdownExportTest {

    @Test
    fun `writes real line breaks and preserves multiline unicode text`() {
        val bookmark = Bookmark(
            bookName = "书名",
            bookAuthor = "作者",
            chapterName = "第一章",
            bookText = "原文一\n原文二",
            content = "笔记"
        )

        assertEquals(
            "## 书名 作者\n\n#### 第一章\n\n###### 原文\n 原文一\n原文二\n\n###### 摘要\n 笔记\n\n",
            export(listOf(bookmark))
        )
    }

    @Test
    fun `writes a heading for each book by the same author`() {
        val bookmarks = listOf(
            Bookmark(bookName = "Alpha", bookAuthor = "Same"),
            Bookmark(bookName = "Beta", bookAuthor = "Same")
        )

        assertEquals(listOf("## Alpha Same", "## Beta Same"), headings(bookmarks))
    }

    @Test
    fun `writes a heading for each author of the same title`() {
        val bookmarks = listOf(
            Bookmark(bookName = "Same", bookAuthor = "Alice"),
            Bookmark(bookName = "Same", bookAuthor = "Bob")
        )

        assertEquals(listOf("## Same Alice", "## Same Bob"), headings(bookmarks))
    }

    @Test
    fun `consecutive bookmarks of one book share a heading`() {
        val bookmarks = listOf(
            Bookmark(bookName = "Alpha", bookAuthor = "Alice", chapterName = "One"),
            Bookmark(bookName = "Alpha", bookAuthor = "Alice", chapterName = "Two")
        )
        val markdown = export(bookmarks)

        assertEquals(listOf("## Alpha Alice"), headings(bookmarks))
        assertEquals(listOf("#### One", "#### Two"), markdown.lines().filter { it.startsWith("#### ") })
    }

    @Test
    fun `empty input writes nothing`() {
        assertEquals("", export(emptyList()))
    }

    private fun headings(bookmarks: List<Bookmark>): List<String> =
        export(bookmarks).lines().filter { it.startsWith("## ") }

    private fun export(bookmarks: List<Bookmark>): String =
        ByteArrayOutputStream().use { output ->
            output.writeBookmarksMarkdown(bookmarks)
            output.toString(Charsets.UTF_8.name())
        }
}
