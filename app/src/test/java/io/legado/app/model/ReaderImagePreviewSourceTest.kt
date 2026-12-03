package io.legado.app.model

import org.junit.Assert.*
import org.junit.Test

class ReaderImagePreviewSourceTest {
    @Test fun `virtual resources and SVG require raster snapshots`() {
        listOf("bubble://paragraph?num=12", "DP:12,{\"click\":\"throw Error()\"}",
            "native://review,{\"nativeCard\":\"abc\"}", "data:image/svg+xml;base64,PHN2Zy8+")
            .forEach { assertTrue(it, ReaderImagePreviewSource.needsSnapshot(it)) }
        listOf("https://a/b.gif", "data:image/png;base64,abc", "/cache/image.jpg")
            .forEach { assertFalse(it, ReaderImagePreviewSource.needsSnapshot(it)) }
    }

    @Test fun `options are removed without consuming data URI comma or embedded query`() {
        assertEquals("bubble://paragraph?num=7", ReaderImagePreviewSource.imagePart("bubble://paragraph?num=7, {\"click\":\"boom\"}"))
        assertEquals("data:image/svg+xml;base64,PHN2Zy8+", ReaderImagePreviewSource.imagePart("data:image/svg+xml;base64,PHN2Zy8+,{\"click\":\"boom\"}"))
        assertEquals("https://a/image?a=1,2", ReaderImagePreviewSource.imagePart("https://a/image?a=1,2"))
    }

    @Test fun `raster sizes preserve whole image aspect and enforce memory budget`() {
        assertEquals(40 to 80, ReaderImagePreviewSource.rasterSize(40f, 80f))
        listOf(2000f to 4000f, 32768f to 32768f, 1080f to 32768f).forEach { (w, h) ->
            val (width, height) = ReaderImagePreviewSource.rasterSize(w, h)!!
            assertTrue(width in 1..1080 && height in 1..32768)
            assertTrue(width.toLong() * height <= 8_388_608)
            assertEquals(w / h, width.toFloat() / height, 0.002f)
        }
        assertNull(ReaderImagePreviewSource.rasterSize(Float.NaN, 80f))
        assertNull(ReaderImagePreviewSource.rasterSize(0f, 80f))
    }

    @Test fun `SVG sniff keeps raster formats on original path`() {
        assertTrue(ReaderImagePreviewSource.isSvgPrefix("\uFEFF<?xml version=\"1.0\"?><svg width=\"40\"/>"))
        assertFalse(ReaderImagePreviewSource.isSvgPrefix("GIF89a-original-animation-frames"))
        assertFalse(ReaderImagePreviewSource.isSvgPrefix("<html>not an image</html>"))
    }

    @Test fun `SVG payload decoding preserves plus signs and ignores click script`() {
        assertEquals("<svg><text>1+2</text></svg>", ReaderImagePreviewSource.svgText("data:image/svg+xml,%3Csvg%3E%3Ctext%3E1+2%3C/text%3E%3C/svg%3E,{\"click\":\"throw Error()\"}"))
        assertEquals("<svg/>", ReaderImagePreviewSource.svgText("DATA:image/svg+xml;base64,PHN2Zy8+,{\"click\":\"boom\"}"))
        assertNull(ReaderImagePreviewSource.svgText("data:image/svg+xml;base64,???"))
        assertNull(ReaderImagePreviewSource.svgText("data:image/png;base64,PHN2Zy8+"))
    }
}
