package io.legado.app.ui.book.read.page.provider

import org.junit.Assert.assertEquals
import org.junit.Test

class ParagraphTextBoundaryTest {
    @Test
    fun `native fallback and outer paragraph share exactly one separator`() {
        val text = StringBuilder("前文")
        text.finishParagraphText()
        text.append("作者")
        text.finishParagraphText()
        text.append("完整评论")
        text.finishParagraphText()
        val nextPosition = text.length
        text.finishParagraphText() // The enclosing source paragraph also finishes here.
        assertEquals(nextPosition, text.length)
        text.append("后文")
        text.finishParagraphText()
        assertEquals("前文\n作者\n完整评论\n后文\n", text.toString())
    }

    @Test
    fun `page boundary offset matches the last paragraph length plus one`() {
        val firstPage = StringBuilder("完整评论")
        firstPage.finishParagraphText()
        firstPage.finishParagraphText()
        val nextPageStart = "完整评论".length + 1
        assertEquals(firstPage.length, nextPageStart)
        val nextPage = StringBuilder("后文")
        nextPage.finishParagraphText()
        assertEquals("完整评论\n后文\n".length, nextPageStart + nextPage.length)
    }
}
