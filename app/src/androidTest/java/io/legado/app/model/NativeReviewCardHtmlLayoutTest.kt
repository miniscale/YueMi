package io.legado.app.model

import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.ImageSpan
import android.text.style.StyleSpan
import androidx.core.text.HtmlCompat
import androidx.core.text.parseAsHtml
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 验证真正 Android HTML/StaticLayout 将卡片独立为一行，同时保留前后正文样式。 */
class NativeReviewCardHtmlLayoutTest {
    private fun source(): String {
        val json = """{"v":1,"kind":"godReview","text":"神评","paragraphId":"12"}"""
        return "data:image/svg+xml;base64,PHN2Zy8+,{\"style\":\"full\",\"click\":\"showBrowser(12)\",\"nativeCard\":\"${json.encodeUtf8().base64()}\"}"
    }

    @Test
    fun nativeCardIsAnIsolatedSpanWithoutBreakingSurroundingStyle() {
        val original = source()
        val protected = NativeReviewCardHtml.protect("<b>甲<img src=\"$original\"/>乙</b>")
        val spanned = protected.html.parseAsHtml(HtmlCompat.FROM_HTML_MODE_COMPACT)
        val spans = spanned.getSpans(0, spanned.length, ImageSpan::class.java)
        assertEquals(1, spans.size)
        assertEquals(original, protected.sources[spans.single().source])
        val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { textSize = 20f }
        val layout = StaticLayout.Builder.obtain(spanned, 0, spanned.length, paint, 400).build()
        val imageStart = spanned.getSpanStart(spans.single())
        val line = layout.getLineForOffset(imageStart)
        val imageLine = spanned.subSequence(layout.getLineStart(line), layout.getLineEnd(line)).toString().trim()
        assertEquals("\uFFFC", imageLine)
        assertTrue(layout.getLineForOffset(spanned.toString().indexOf('甲')) < line)
        assertTrue(layout.getLineForOffset(spanned.toString().indexOf('乙')) > line)
        for (char in listOf('甲', '乙')) {
            val index = spanned.toString().indexOf(char)
            assertTrue(spanned.getSpans(index, index + 1, StyleSpan::class.java).isNotEmpty())
        }
        assertFalse(spanned.toString().contains("nativeCard"))
    }
}
