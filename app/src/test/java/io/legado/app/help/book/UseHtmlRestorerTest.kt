package io.legado.app.help.book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class UseHtmlRestorerTest {
    private val formats = listOf("{usehtml_" to "}", "特殊格式的占位不应该被看见" to "。")

    @Test
    fun emptyMapReturnsOriginalText() {
        val text = "普通正文\n{usehtml_0}"
        assertSame(text, text.restoreUseHtml(emptyMap()))
    }

    @Test
    fun noKnownMarkersAfterFilteringReturnsOriginalText() {
        val blocks = mapOf("{usehtml_0}" to "<a>", "{usehtml_1}" to "<b>")
        val text = "未命中 {usehtml_00} {usehtml_9} {usehtml_x}"
        assertSame(text, text.restoreUseHtml(blocks))
    }

    @Test
    fun singleEntryRestoresEveryOccurrenceWithoutExpandingItself() {
        val key = "{usehtml_0}"
        val html = "<usehtml>\$1\\路径$key</usehtml>"
        assertEquals("$html/$html", "$key/$key".restoreUseHtml(mapOf(key to html)))
    }

    @Test
    fun fiftyBlocksKeepLiteralTextRepeatedKeysAndUnknownMarkers() {
        for ((prefix, suffix) in formats) {
            val line = if (suffix == "。") "\n" else ""
            val blocks = (0 until 50).associate { index ->
                "$prefix$index$suffix" to "$line<usehtml>第${index}段 \$1 \\ \${name}</usehtml>$line"
            }
            val text = "原文${prefix}1$suffix" + blocks.keys.reversed().joinToString("") +
                "${prefix}01$suffix${prefix}50$suffix${prefix}999999999999999$suffix$prefix"
            assertLikeSequentialReplace(text, blocks)
        }
    }

    @Test
    fun nestedMarkersExpandOnlyInMapOrder() {
        for ((prefix, suffix) in formats) {
            val a = "${prefix}0$suffix"
            val b = "${prefix}1$suffix"
            val blocks = linkedMapOf(a to "<usehtml>$b</usehtml>", b to "\n<usehtml>$a</usehtml>\n")
            assertLikeSequentialReplace("$a$b", blocks)
            assertLikeSequentialReplace("$a$b", blocks.entries.reversed().associate { it.toPair() })
        }
    }

    @Test
    fun partialOrEmptyReplacementsCanCreateAnotherMarkerAcrossBoundaries() {
        for ((prefix, suffix) in formats) {
            val a = "${prefix}0$suffix"
            val b = "${prefix}1$suffix"
            for (split in 1 until b.length) {
                val left = b.take(split)
                val right = b.drop(split)
                assertLikeSequentialReplace("$a$right", mapOf(a to left, b to "<b>"))
                assertLikeSequentialReplace("$left$a", mapOf(a to right, b to "<b>"))
                assertLikeSequentialReplace("$left$a$right", mapOf(a to "", b to "<b>"))
            }
        }
    }

    @Test
    fun overlappingKeysRespectFirstReplacement() {
        val blocks = linkedMapOf("{usehtml_" to "<前缀>", "{usehtml_0}" to "<完整>")
        assertLikeSequentialReplace("{usehtml_0}", blocks)
    }

    private fun assertLikeSequentialReplace(text: String, blocks: Map<String, String>) {
        var expected = text
        blocks.forEach { (key, html) -> expected = expected.replace(key, html) }
        assertEquals(expected, text.restoreUseHtml(blocks))
    }
}
