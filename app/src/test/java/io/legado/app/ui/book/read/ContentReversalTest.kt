package io.legado.app.ui.book.read

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class ContentReversalTest {
    @Test
    fun `reversal keeps previous code point semantics including unpaired surrogates`() {
        val random = Random(42)
        val cases = listOf("", "中文abc\n", "甲😀乙🚀", "a\uD800b\uDC00", "\uDC00\uD800") +
            List(500) { CharArray(random.nextInt(100)) { random.nextInt(65536).toChar() }.concatToString() }
        cases.forEach { content ->
            val expected = StringBuilder()
            var start = 0
            while (start < content.length) {
                val end = Character.offsetByCodePoints(content, start, 1)
                expected.insert(0, content.substring(start, end))
                start = end
            }
            assertEquals(expected.toString(), reverseContentCodePoints(content))
        }
    }

    @Test
    fun `large chapter remains intact`() {
        val content = "中文😀abc\n".repeat(100_000)
        assertEquals("\ncba😀文中".repeat(100_000), reverseContentCodePoints(content))
    }
}
