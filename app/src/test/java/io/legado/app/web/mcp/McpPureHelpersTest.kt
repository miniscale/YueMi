package io.legado.app.web.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class McpPureHelpersTest {
    @Test
    fun truncatedChapterRangeHasContinuation() {
        val page = McpChapterPaging.page((0..9).toList(), 2, null, 3)
        assertEquals(listOf(2, 3, 4), page.indexes)
        assertEquals(10, page.rangeEnd)
        assertEquals(5, page.nextStart)
        assertTrue(page.hasMore)
        assertEquals(5, page.remaining)
        assertFalse(McpChapterPaging.page((0..9).toList(), 10, null, 3).hasMore)
    }

    @Test
    fun queryIsLiteralAndSnippetsAreBounded() {
        val query = McpTextQuery.compile("[a]", false)
        assertEquals(2, query.count("[a] [a] aa"))
        val body = "x".repeat(5000) + "[a]" + "y".repeat(5000)
        val snippet = query.snippets(body, 1, 10000).single()
        assertTrue(snippet.length <= McpTextQuery.MAX_SNIPPET_CHARS)
        assertTrue(snippet.contains("[a]"))
    }

    @Test
    fun imageSanitizationAndUnicodeWindowsKeepTextIntact() {
        val text = "A<img src=\"data:image/png;base64,AAAA\" alt=\"图\">B<img src=\"x\">C"
        assertEquals("A图B[图片]C", McpTextSanitizer.forModel(text))
        val window = mcpTextWindow("A😀B", 1, 1)
        assertEquals("😀", window["content"])
        assertEquals(3, window["next_offset"])
    }
}
