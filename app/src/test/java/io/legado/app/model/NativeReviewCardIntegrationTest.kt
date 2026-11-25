package io.legado.app.model

import io.legado.app.constant.AppPattern
import io.legado.app.utils.HtmlFormatter
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 验证 nativeCard 沿用实际正文图片格式化与匹配链路，不泄漏进正文文本。 */
class NativeReviewCardIntegrationTest {
    private fun source(version: Int = 1, paragraph: String = "12"): String {
        val json = """{"v":$version,"kind":"godReview","text":"完整神评😀","paragraphId":"$paragraph"}"""
        return "data:image/svg+xml;base64,PHN2Zy8+,{\"style\":\"full\",\"click\":\"showBrowser($paragraph)\",\"nativeCard\":\"${json.encodeUtf8().base64()}\"}"
    }

    @Test
    fun `formatter preserves SVG metadata and original click`() {
        val raw = source()
        val formatted = HtmlFormatter.formatKeepImg("<p>正文<img src=\"$raw\"/></p>")
        val matcher = AppPattern.imgPattern.matcher(formatted)
        assertTrue(matcher.find())
        assertEquals(raw, matcher.group(1))
        assertNotNull(NativeReviewCard.parse(matcher.group(1)!!))
        assertFalse(matcher.find())
    }

    @Test
    fun `adjacent cards remain separate sources`() {
        val first = source(paragraph = "12")
        val second = source(paragraph = "13")
        val formatted = HtmlFormatter.formatKeepImg("<img src=\"$first\"/><img src=\"$second\"/>")
        val matcher = AppPattern.imgPattern.matcher(formatted)
        assertTrue(matcher.find())
        assertEquals(first, matcher.group(1))
        assertTrue(matcher.find())
        assertEquals(second, matcher.group(1))
        assertFalse(matcher.find())
    }

    @Test
    fun `unsupported version retains complete SVG fallback`() {
        val raw = source(version = 2)
        val formatted = HtmlFormatter.formatKeepImg("<img src=\"$raw\"/>")
        val matcher = AppPattern.imgPattern.matcher(formatted)
        assertTrue(matcher.find())
        assertEquals(raw, matcher.group(1))
        assertTrue(NativeReviewCard.hasMetadata(raw))
        assertNull(NativeReviewCard.parse(raw))
    }

    @Test
    fun `card payload and review text do not enter word count text`() {
        val formatted = HtmlFormatter.formatKeepImg("正文甲<img src=\"${source()}\"/>正文乙")
        val body = AppPattern.imgPattern.matcher(formatted).replaceAll("").trim()
        assertEquals("正文甲正文乙", body)
        assertFalse(body.contains("完整神评"))
        assertFalse(body.contains("nativeCard"))
    }
}
