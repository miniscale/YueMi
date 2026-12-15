package io.legado.app.model

import io.legado.app.data.entities.BookChapter
import io.legado.app.ui.book.read.page.entities.TextChapter
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChapterReviewIndexTest {
    @Test
    fun `a hidden title and chapter metadata do not create an entry`() {
        val chapter = TextChapter.emptyTextChapter.copy(
            chapter = BookChapter(imgUrl = """dp:8,{"click":"showBrowser(-1)"}"""),
        ).apply { isCompleted = true }
        assertTrue(ChapterReviewIndex.collect(chapter).isEmpty())
    }

    @Test
    fun `only real markers are kept in reading order with the first validated action`() {
        val title = """dp:8,{"click":"showBrowser(-1)"}"""
        val bubble = ParagraphReviewNavigator.preserveMarker(
            marker("27"), "bubble://paragraph?displayText=12&num=12&status=normal",
        )
        val entries = ChapterReviewIndex.Builder().apply {
            line(1, "章节标题꧁")
            image(title, null)
            line(2, "没有段评")
            line(3, "　　跨页开头")
            line(3, "接着正文袮")
            image(bubble, " showBrowser ( 27 ); ")
            line(3, "还有后文")
            line(4, "重复项")
            image(marker("27", "dp:90"), null)
            line(5, "内联\uFFFC")
            image(marker("4", "https://example.invalid/42.png"), null)
        }.build()
        assertEquals(
            listOf(
                ChapterReviewEntry("-1", title, "showBrowser(-1)", 8L, "章节标题"),
                ChapterReviewEntry("27", bubble, " showBrowser ( 27 ); ", 12L, "跨页开头接着正文还有后文"),
                ChapterReviewEntry("4", marker("4", "https://example.invalid/42.png"), "showBrowser(4)", null, "内联"),
            ),
            entries,
        )
    }

    @Test
    fun `missing malformed or mismatched actions do not reserve an id`() {
        val entries = ChapterReviewIndex.Builder().apply {
            line(6, "showBrowser(6)")
            image("""dp:1,{"click":"showBrowser(6)"}""", null)
            image(marker("6").replace(ParagraphReviewProtocol.MARKER, "unknown"), null)
            image(marker("6").replace("showBrowser(6)", ""), null)
            image(marker("6"), "showBrowser(7)")
            image(marker("6"), "showBrowser(6);other()")
            image(marker("6").dropLast(1), null)
            line(8, "真实段落")
            image(marker("6", "dp:0"), null)
        }.build()
        assertEquals(ChapterReviewEntry("6", marker("6", "dp:0"), "showBrowser(6)", 0L, "真实段落"), entries.single())
    }

    @Test
    fun `counts use only exact visible numbers and validated card totals`() {
        val svg = """<svg><text x="23">17</text></svg>""".encodeUtf8().base64()
        val card = """{"v":1,"kind":"chapterSay","totalCount":83,"reviews":[]}""".encodeUtf8().base64()
        val entries = ChapterReviewIndex.Builder().apply {
            line(1, " ")
            image(marker("5", "data:image/svg+xml;base64,$svg"), null)
            image(marker("7", "bubble://paragraph?num=123&displayText=99%2B"), null)
            image(marker("8", "dp:99999999999999999999"), null)
            image(marker("9", "dp:-4"), null)
            image(marker("11", "bubble://paragraph?num=2147483648"), null)
            image(marker("-10", "dp:作家说"), null)
            image(marker("0", "native://review").dropLast(1) + ""","nativeCard":"$card"}""", null)
        }.build()
        assertEquals(listOf(17L, null, null, null, 2147483648L, null, 83L), entries.map { it.count })
        assertTrue(entries.all { it.excerpt.isEmpty() })
    }

    @Test
    fun `excerpt is bounded and does not cut a supplementary character in half`() {
        val entry = ChapterReviewIndex.Builder().apply {
            line(1, "文" + "🙂".repeat(200))
            image(marker("1"), null)
        }.build().single()
        assertTrue(entry.excerpt.length in 2..80)
        assertFalse(entry.excerpt.last().isHighSurrogate())
    }

    private fun marker(id: String, prefix: String = "dp:1") =
        """$prefix,{"nativeReview":"${ParagraphReviewProtocol.MARKER}","paragraphId":"$id","pclick":"showBrowser($id)"}"""
}
