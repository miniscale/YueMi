package io.legado.app.ui.book.read.page.provider

import io.legado.app.model.ReaderVideoParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderVideoLayoutTest {
    @Test
    fun mixedVideoKeepsTextOnBothSidesAndDropsIndentOnlyParagraphs() {
        val blocks = splitReaderVideoBlocks(listOf("　　<video src='v.mp4'></video>后文"), "https://example.com/a/1.html", false)
        assertEquals(2, blocks.size)
        assertEquals("https://example.com/a/v.mp4", ReaderVideoParser.parse(blocks[0])!!.src)
        assertEquals("后文", blocks[1])
    }

    @Test
    fun htmlStyleRemainsWrappedAroundEachTextFragment() {
        val blocks = splitReaderVideoBlocks(listOf("<usehtml><b>前文</b><video src='v.mp4'></video><i>后文</i></usehtml>"), null, true)
        assertEquals(3, blocks.size)
        assertEquals("<usehtml><b>前文</b></usehtml>", blocks[0])
        assertTrue(blocks[1].startsWith("<video"))
        assertEquals("<usehtml><i>后文</i></usehtml>", blocks[2])
    }

    @Test
    fun styleThatSpansVideoIsClosedAndReopened() {
        val blocks = splitReaderVideoBlocks(listOf("<usehtml><b>前<video src='v.mp4'></video>后</b></usehtml>"), null, true)
        assertEquals("<usehtml><b>前</b></usehtml>", blocks[0])
        assertEquals("<usehtml><b>后</b></usehtml>", blocks[2])
    }

    @Test
    fun emptyHtmlClosuresAfterSplitDoNotHideTerminalVideo() {
        for (tag in listOf("b", "p", "div")) {
            val blocks = splitReaderVideoBlocks(
                listOf("<usehtml><$tag>前<video src='v.mp4'></video></$tag></usehtml>"), null, true,
            )
            assertEquals("<usehtml><$tag></$tag></usehtml>", blocks.last())
            val lastIndex = lastReaderVideoContentIndex(blocks, true, false)
            assertEquals(1, lastIndex)
            val geometry = readerVideoGeometry(400f, 800f, 150f, 20f, terminal = lastIndex == 1, scrolling = false)
            assertEquals(650f, geometry.height, 0f)
        }
    }

    @Test
    fun terminalSelectionPreservesImagesReviewsBreaksAndConfiguredBlankLines() {
        val video = "<video src='v.mp4'></video>"
        for (tail in listOf("<usehtml><img src='poster.jpg'></usehtml>", "<img src='native-review:123'>", "<usehtml><br></usehtml>", "<usehtml><p><br></p></usehtml>", "<usehtml><div><img src='native-review:123'></div></usehtml>", "[newpage]", "后文")) {
            assertEquals(1, lastReaderVideoContentIndex(listOf(video, tail), true, false))
        }
        assertEquals(0, lastReaderVideoContentIndex(listOf(video, ""), true, false))
        assertEquals(1, lastReaderVideoContentIndex(listOf(video, ""), true, true))
        assertEquals(1, lastReaderVideoContentIndex(listOf(video, "<usehtml><b></b></usehtml>"), false, false))
    }

    @Test
    fun epubAlreadyResolvedPathIsPreservedAndOrdinaryParagraphsAreUntouched() {
        val blocks = splitReaderVideoBlocks(listOf("正文", "<video src='OPS/media/a.mp4'></video>", ""), null, false)
        assertEquals("正文", blocks[0])
        assertEquals("OPS/media/a.mp4", ReaderVideoParser.parse(blocks[1])!!.src)
        assertEquals("", blocks[2])
    }
}
