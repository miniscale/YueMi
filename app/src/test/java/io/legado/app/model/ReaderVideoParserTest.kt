package io.legado.app.model

import io.legado.app.help.book.ContentHelp
import io.legado.app.utils.HtmlFormatter
import org.junit.Assert.*
import org.junit.Test
import java.net.URL

class ReaderVideoParserTest {
    @Test fun parsesSourceAttributesAndResolvesAgainstTheResponsePage() {
        val html = """<VIDEO poster='../img/p.jpg' title='演示 &quot;一&quot;'>
            <source src='../media/a.mp4?a=1&amp;b=2' type='video/mp4'>
            <source src='ignored.webm'></VIDEO>"""
        assertEquals(
            ReaderVideo("https://example.com/media/a.mp4?a=1&b=2", "https://example.com/img/p.jpg", "演示 \"一\"", "video/mp4"),
            ReaderVideoParser.parse(html, "https://example.com/chapters/one.html"),
        )
    }

    @Test fun directSourceWinsAndUnquotedSourceIsAccepted() {
        assertEquals("first.mp4", ReaderVideoParser.parse("<video src=first.mp4><source src='second.mp4'></video>")?.src)
        assertEquals("https://cdn.example.com/a.mp4", ReaderVideoParser.parse("<video src='//cdn.example.com/a.mp4'></video>", "https://example.com/a")?.src)
        assertNull(ReaderVideoParser.parse("<video poster='p.jpg'></video>"))
        assertNull(ReaderVideoParser.parse("<video src='javascript:evil()'></video>"))
    }

    @Test fun preservesRequestOptionsAndEpubRelativePaths() {
        val video = ReaderVideoParser.parse("""<video src='../media/片段.mp4,{&quot;headers&quot;:{&quot;Referer&quot;:&quot;https://r.example/&quot;}}'></video>""", "OPS/Text/c1.xhtml")!!
        assertEquals("OPS/media/片段.mp4,{\"headers\":{\"Referer\":\"https://r.example/\"}}", video.src)
    }

    @Test fun serializationIsSingleLineAndRoundTripsQuotesEntitiesAndNewlines() {
        val video = ReaderVideo("https://e/a.mp4?a=1&b=\"x\"", "p.jpg", "a\nb < c \"d\"", "video/mp4")
        val html = ReaderVideoParser.toHtml(video)
        assertFalse(html.contains('\n'))
        assertEquals(video, ReaderVideoParser.parse(html))
    }

    @Test fun replacementPreservesSurroundingTextAndIgnoresTagsInCommentsOrScripts() {
        val html = "  before\n\n<video src='a.mp4'></video> middle <video src=\"b.mp4\"></video> after  "
        val matches = ReaderVideoParser.findAll(html)
        assertEquals(listOf("a.mp4", "b.mp4"), matches.map { it.video.src })
        assertTrue(html.substring(matches[0].start, matches[0].endExclusive).startsWith("<video"))
        val normalized = ReaderVideoParser.normalizeHtml(html)
        assertTrue(normalized.startsWith("  before\n\n"))
        assertTrue(normalized.endsWith(" after  "))
        assertTrue(ReaderVideoParser.findAll("<!-- <video src='bad.mp4'></video> --><script>var x=\"<video src='bad.mp4'></video>\";</script>").isEmpty())
    }

    @Test fun htmlCleaningRetainsVideosAndDoesNotChangeOrdinaryFormatting() {
        val input = "<p>前文</p><p><video poster='p.jpg'><source src='a.mp4' type='video/mp4'></video></p><p>后文</p>"
        for (keepBlank in listOf(false, true)) {
            val formatted = HtmlFormatter.formatKeepImg(input, URL("https://example.com/c/one"), keepBlank)
            assertEquals(ReaderVideo("https://example.com/c/a.mp4", "https://example.com/c/p.jpg", mimeType = "video/mp4"), ReaderVideoParser.parse(formatted))
            assertTrue(formatted.contains("前文"))
            assertTrue(formatted.contains("后文"))
        }
        assertEquals(HtmlFormatter.format("<p>甲</p><p>乙</p>"), HtmlFormatter.formatKeepImg("<p>甲</p><p>乙</p>"))
    }

    @Test fun entityDecodeDoesNotReopenSerializedAttributes() {
        val video = ReaderVideo("https://e/a.mp4,{\"headers\":{\"Referer\":\"https://r.example/\"}}", title = "引号\"和\n换行")
        val content = "甲&amp;乙" + ReaderVideoParser.toHtml(video)
        val decoded = HtmlFormatter.unescapeHtmlKeepVideo(content)
        assertTrue(decoded.startsWith("甲&乙"))
        assertEquals(video, ReaderVideoParser.parse(decoded))
        assertFalse(decoded.contains('\n'))
    }

    @Test fun resourceOriginsAreResolvedBeforeEpubResourcesAreCombined() {
        val first = ReaderVideoParser.normalizeHtml("<video src='../media/a.mp4'></video>", "OPS/Text/one.xhtml")
        val second = ReaderVideoParser.normalizeHtml("<video><source src='../media/b.mp4'></video>", "OPS/Other/Text/two.xhtml")
        assertEquals(listOf("OPS/media/a.mp4", "OPS/Other/media/b.mp4"), ReaderVideoParser.findAll(first + "\n" + second).map { it.video.src })
    }

    @Test fun unclosedVideoDoesNotSwallowFollowingText() {
        val normalized = ReaderVideoParser.normalizeHtml("前文<video src='a.mp4'>后文")
        assertTrue(normalized.endsWith("后文"))
        assertEquals("a.mp4", ReaderVideoParser.parse(normalized)?.src)
    }

    @Test fun videosInsideUseHtmlRetainResponseOriginsAndSurroundingMarkup() {
        val prefix = "<usehtml><section class='wide' data-keep='a &amp; b'>前文<br>"
        val suffix = "<span title='保留原样'>后文</span></section></usehtml>"
        val first = ReaderVideoParser.normalizeHtml(
            prefix + "<video src='../media/one.mp4' poster='../posters/one.jpg'></video>" + suffix,
            "https://cdn.example.com/parts/segment2/page.html",
        )
        val second = ReaderVideoParser.normalizeHtml(
            prefix + "<video><source src='../media/two.mp4' type='video/mp4'></video>" + suffix,
            "https://other.example.com/read/pages/3.html",
        )
        assertTrue(first.startsWith(prefix))
        assertTrue(first.endsWith(suffix))
        assertTrue(second.startsWith(prefix))
        assertTrue(second.endsWith(suffix))
        // 片段复原到合并章节后，布局即使用首章基址兜底，也不能覆盖各响应页的地址。
        val videos = ReaderVideoParser.findAll(first + "\n" + second, "https://origin.example.com/book/chapter.html")
        assertEquals(listOf("https://cdn.example.com/parts/media/one.mp4", "https://other.example.com/read/media/two.mp4"), videos.map { it.video.src })
        assertEquals("https://cdn.example.com/parts/posters/one.jpg", videos.first().video.poster)
        assertEquals("video/mp4", videos.last().video.mimeType)
    }

    @Test fun protectedVideoSurvivesResegmentationAndTextReplacement() {
        val video = ReaderVideo("https://e/傳統.mp4", title = "不要替换")
        val protectedVideo = ReaderVideoParser.protect("前文。" + ReaderVideoParser.toHtml(video) + "后文。")
        val processed = ContentHelp.reSegment(protectedVideo.text, "标题").replace("不要替换", "已替换")
        assertEquals(video, ReaderVideoParser.parse(protectedVideo.restore(processed)))
    }
}
