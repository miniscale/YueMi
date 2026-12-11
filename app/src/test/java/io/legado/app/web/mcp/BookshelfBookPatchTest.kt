package io.legado.app.web.mcp

import com.google.gson.JsonParser
import io.legado.app.data.entities.Book
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BookshelfBookPatchTest {
    @Test
    fun `partial patch preserves progress and local volume fields`() {
        val existing = Book(bookUrl = " exact URL ", name = "书名", author = "作者",
            durChapterIndex = 23, durChapterPos = 456, durVolumeIndex = 2, chapterInVolumeIndex = 7)
        val patch = JsonParser.parseString("""{"book_url":" exact URL ","custom_tag":"A"}""").asJsonObject
        val result = BookshelfMcpTools.mergeBookPatch(existing, patch)
        assertEquals(23, result.durChapterIndex)
        assertEquals(456, result.durChapterPos)
        assertEquals(2, result.durVolumeIndex)
        assertEquals(7, result.chapterInVolumeIndex)
        assertEquals("A", result.customTag)
        assertEquals(" exact URL ", result.bookUrl)
    }

    @Test
    fun `creation starts with entity defaults and nullable fields can be cleared`() {
        val patch = JsonParser.parseString("""{"bookUrl":"u","name":"书名","customTag":null}""").asJsonObject
        val result = BookshelfMcpTools.mergeBookPatch(null, patch)
        assertEquals("", result.author)
        assertTrue(result.canUpdate)
        assertNull(result.customTag)
    }

    @Test
    fun `patch cannot change identity or null a required field`() {
        val existing = Book(bookUrl = "u", name = "书名")
        for (json in listOf("""{"bookUrl":"other"}""", """{"bookUrl":"u","name":null}""")) {
            assertTrue(runCatching {
                BookshelfMcpTools.mergeBookPatch(existing, JsonParser.parseString(json).asJsonObject)
            }.exceptionOrNull() is IllegalArgumentException)
        }
    }
}
