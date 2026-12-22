package io.legado.app.web.mcp

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class McpPureHelpersTest {
    @Test
    fun fieldWindowSizeRejectsInvalidTypesAndRanges() {
        val definitions = listOf(McpModuleSupport.tool("book_source_get", "", mapOf(
            "max_chars" to McpModuleSupport.bookSourceGetMaxChars
        )))
        for (value in listOf("1.5", "2147483648", "0", "-1", "100001", "\"20\"", "null", "true")) {
            val args = JsonParser.parseString("""{"max_chars":$value}""").asJsonObject
            assertThrows("max_chars=$value", IllegalArgumentException::class.java) {
                McpModuleSupport.validate("book_source_get", args, definitions)
            }
        }
        for (value in listOf(1, 20000, 100000)) {
            val args = JsonParser.parseString("""{"max_chars":$value}""").asJsonObject
            McpModuleSupport.validate("book_source_get", args, definitions)
            assertEquals(value, with(McpModuleSupport) { args.int("max_chars", 20000, 1, 100000) })
        }
    }

    @Test
    fun inlineFieldThresholdIsExclusive() {
        val source = com.google.gson.JsonObject().apply {
            addProperty("below", "x".repeat(32767))
            addProperty("at", "x".repeat(32768))
            addProperty("above", "x".repeat(32769))
        }
        assertEquals(mapOf("above" to 32769), McpSourceFieldWindow.largeStringFields(source))
    }

    @Test
    fun largeStringFieldsOnlyListsOversizedTopLevelStrings() {
        val source = JsonParser.parseString("""{"short":"abc","number":42,"nested":{"text":"kept"}}""").asJsonObject
        source.addProperty("mainJs", "x".repeat(32769))
        assertEquals(mapOf("mainJs" to 32769), McpSourceFieldWindow.largeStringFields(source))
        assertTrue(source.has("mainJs"))
    }

    @Test
    fun sourceFieldWindowsHaveStableHashAndUtf16Offsets() {
        val source = JsonParser.parseString("""{"mainJs":"A😀B","hash":"abc","empty":"","number":7}""").asJsonObject
        val first = McpSourceFieldWindow.readField(source, "mainJs", 0, 2)!!
        assertEquals("A", first["content"])
        assertEquals(0, first["offset"])
        assertEquals(1, first["next_offset"])
        assertEquals(4, first["total_chars"])
        val emoji = McpSourceFieldWindow.readField(source, "mainJs", 2, 1)!!
        assertEquals("😀", emoji["content"])
        assertEquals(1, emoji["offset"])
        assertEquals(3, emoji["next_offset"])
        assertEquals(first["sha256"], emoji["sha256"])
        val expectedHash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        val hashWindow = McpSourceFieldWindow.readField(source, "hash", 0, 1)!!
        assertEquals(expectedHash, hashWindow["sha256"])
        assertEquals(null, McpSourceFieldWindow.readField(source, "missing", 0, 1))
        assertEquals("7", McpSourceFieldWindow.readField(source, "number", 0, 1)!!["content"])
        assertEquals(null, McpSourceFieldWindow.readField(source, "empty", 0, 1)!!["next_offset"])
        val past = McpSourceFieldWindow.readField(source, "mainJs", Int.MAX_VALUE, 2)!!
        assertEquals("", past["content"])
        assertEquals(4, past["offset"])
        assertEquals(null, past["next_offset"])
    }

    @Test
    fun sourceFieldCanBeReassembledOneWindowAtATime() {
        val body = "A😀B𠀀末".repeat(20)
        val source = com.google.gson.JsonObject().apply { addProperty("mainJs", body) }
        for (size in 1..7) {
            var offset = 0
            val assembled = StringBuilder()
            do {
                val window = McpSourceFieldWindow.readField(source, "mainJs", offset, size)!!
                assembled.append(window["content"])
                val next = window["next_offset"] as Int?
                assertTrue(next == null || next > offset)
                offset = next ?: break
            } while (true)
            assertEquals(body, assembled.toString())
        }
    }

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
