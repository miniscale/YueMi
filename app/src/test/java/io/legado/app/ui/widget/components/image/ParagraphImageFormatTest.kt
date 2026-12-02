package io.legado.app.ui.widget.components.image

import org.junit.Assert.*
import org.junit.Test

class ParagraphImageFormatTest {
    @Test fun `GIF routes to drawable even without animation metadata`() {
        assertTrue(paragraphImageNeedsDrawable("GIF89a".toByteArray()))
        assertFalse(paragraphImageNeedsDrawable(byteArrayOf()))
    }

    @Test fun `WebP animation bit selects drawable but static WebP stays tiled`() {
        val header = ByteArray(30)
        "RIFF".toByteArray().copyInto(header, 0)
        "WEBPVP8X".toByteArray().copyInto(header, 8)
        header[20] = 2
        assertTrue(paragraphImageNeedsDrawable(header))
        header[20] = 16
        assertFalse(paragraphImageNeedsDrawable(header))
        assertFalse(paragraphImageNeedsDrawable(header.copyOf(20)))
    }

    @Test fun `BMP uses bounded drawable while JPEG and PNG retain tiling`() {
        val bmp = "BM-original".toByteArray()
        assertTrue(paragraphImageNeedsDrawable(bmp))
        assertFalse(paragraphImageIsAnimated(bmp))
        assertFalse(paragraphImageNeedsDrawable(byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte())))
        assertFalse(paragraphImageNeedsDrawable(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47)))
        assertTrue(paragraphImageIsAnimated("GIF89a".toByteArray()))
    }

    @Test fun `animation budget rejects huge dimensions and encoded buffers`() {
        assertTrue(paragraphAnimationWithinBudget(640, 480, 400_000))
        assertTrue(paragraphAnimationWithinBudget(2048, 2048, 16L * 1024 * 1024))
        assertFalse(paragraphAnimationWithinBudget(2048, 2049, 400_000))
        assertFalse(paragraphAnimationWithinBudget(Int.MAX_VALUE, Int.MAX_VALUE, 1))
        assertFalse(paragraphAnimationWithinBudget(0, 480, 1))
        assertFalse(paragraphAnimationWithinBudget(640, 480, 16L * 1024 * 1024 + 1))
    }
}
