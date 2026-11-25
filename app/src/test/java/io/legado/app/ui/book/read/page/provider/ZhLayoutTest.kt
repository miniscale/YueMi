package io.legado.app.ui.book.read.page.provider

import android.text.TextPaint
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Test

class ZhLayoutTest {

    @Test
    fun `last overflowing supplementary character is kept whole`() {
        val words = listOf("a", "😀")
        val layout = layout(words, listOf(10f, 10f), width = 10)

        assertEquals(listOf("a", "😀"), lines(layout, words))
    }

    @Test
    fun `last overflowing combining cluster is kept whole`() {
        val words = listOf("a", "e\u0301")
        val layout = layout(words, listOf(10f, 10f), width = 10)

        assertEquals(listOf("a", "e\u0301"), lines(layout, words))
    }

    @Test
    fun `opening punctuation moves with the final supplementary character`() {
        val words = listOf("甲", "“", "😀")
        val layout = layout(words, listOf(10f, 10f, 10f), width = 20)

        assertEquals(listOf("甲", "“😀"), lines(layout, words))
    }

    @Test
    fun `punctuation recheck carries every UTF16 unit to the final line`() {
        val words = listOf("甲", "“", "😀", "，", "。")
        val layout = layout(words, listOf(10f, 10f, 10f, 5f, 5f), width = 35)

        assertEquals(listOf("甲", "“😀，。"), lines(layout, words))
    }

    @Test
    fun `compressed closing punctuation does not add an empty final line`() {
        val words = listOf("甲", "乙", "，", "。")
        val layout = layout(words, List(words.size) { 10f }, width = 30)

        assertEquals(listOf("甲乙，。"), lines(layout, words))
    }

    @Test
    fun `paragraph that fits keeps its final cluster`() {
        val words = listOf("a", "😀")
        val layout = layout(words, listOf(10f, 10f), width = 20)

        assertEquals(listOf("a😀"), lines(layout, words))
    }

    @Test
    fun `punctuation recheck maps utf16 line starts back to word indices`() {
        val words = listOf("😀", "😀", "😀", "甲", "“", "😀", "，", "。")
        val widths = listOf(10f, 10f, 10f, 10f, 10f, 10f, 5f, 5f)
        val layout = layout(words, widths, width = 35)

        assertEquals(listOf("😀😀😀", "甲", "“😀，。"), lines(layout, words))
    }

    @Test
    fun `long paragraph preserves line offsets and widths across array growth`() {
        val words = List(4096) { if (it % 2 == 0) "字" else "😀" }
        val layout = layout(words, List(words.size) { 10f }, width = 10)

        assertEquals(words, lines(layout, words))
        for (line in 0 until layout.getLineCount()) {
            assertEquals(10f, layout.getLineWidth(line), 0f)
        }
    }

    private fun layout(words: List<String>, widths: List<Float>, width: Int): ZhLayout {
        val paint = mockk<TextPaint> {
            every { measureText("我") } returns 10f
            every { letterSpacing } returns 0f
            every { textSize } returns 10f
        }
        return ZhLayout(
            text = words.joinToString(""),
            textPaint = paint,
            width = width,
            words = words,
            widths = widths,
            indentSize = 0,
        )
    }

    private fun lines(layout: ZhLayout, words: List<String>): List<String> {
        val text = words.joinToString("")
        return List(layout.getLineCount()) { line ->
            text.substring(layout.getLineStart(line), layout.getLineStart(line + 1))
        }
    }
}
