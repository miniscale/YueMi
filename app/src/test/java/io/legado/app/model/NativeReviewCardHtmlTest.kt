package io.legado.app.model

import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 块图在 HTML 解析前隔离，保留完整嵌套样式及原始 src，避免字符行与卡片重叠。 */
class NativeReviewCardHtmlTest {
    private fun source(version: Int = 1): String {
        val json = """{"v":$version,"kind":"godReview","text":"神评😀","paragraphId":"12"}"""
        return "data:image/svg+xml;base64,PHN2Zy8+,{\"style\":\"full\",\"click\":\"showBrowser(12)\",\"nativeCard\":\"${json.encodeUtf8().base64()}\"}"
    }

    @Test
    fun `inline HTML styles remain around an isolated card line`() {
        val raw = source()
        val protected = NativeReviewCardHtml.protect("<p><b>甲<img src=\"$raw\"/>乙</b></p>")
        val marker = protected.sources.keys.single()
        assertEquals(raw, protected.sources[marker])
        assertEquals("<p><b>甲<br><img src=\"$marker\"><br>乙</b></p>", protected.html)
        assertFalse(protected.html.contains("nativeCard"))
    }

    @Test
    fun `unsupported card still retains original SVG fallback source`() {
        val raw = source(2)
        val protected = NativeReviewCardHtml.protect("<img src=\"$raw\"/>")
        assertEquals(raw, protected.sources.values.single())
        assertTrue(protected.html.startsWith("<br><img src=\""))
    }

    @Test
    fun `adjacent cards preserve order without changing other markup`() {
        val first = source()
        val second = source(2)
        val protected = NativeReviewCardHtml.protect("甲<img src=\"$first\"/><i>乙</i><img src=\"$second\"/>丙")
        assertEquals(listOf(first, second), protected.sources.values.toList())
        assertTrue(protected.html.contains("<i>乙</i>"))
        assertTrue(protected.html.endsWith("<br>丙"))
    }

    @Test
    fun `native carriers including damaged metadata are protected before HTML parsing`() {
        for (raw in listOf(source().replace("data:image/svg+xml;base64,PHN2Zy8+", "native://review"),
            "native://review,{\"nativeCard\":\"broken\"}")) {
            val protected = NativeReviewCardHtml.protect("<b>甲<img src=\"$raw\"/>乙</b>")
            assertEquals(raw, protected.sources.values.single())
            assertTrue(protected.html.startsWith("<b>甲<br>"))
        }
    }

    @Test
    fun `ordinary SVG and text images stay untouched`() {
        val plain = "<b>正文</b><img src=\"data:image/svg+xml;base64,PHN2Zy8+\"/>"
        val result = NativeReviewCardHtml.protect(plain)
        assertEquals(plain, result.html)
        assertTrue(result.sources.isEmpty())
        val inline = "<img src=\"${source().replace("\"full\"", "\"TEXT\"")}\"/>"
        assertEquals(inline, NativeReviewCardHtml.protect(inline).html)
    }
}
