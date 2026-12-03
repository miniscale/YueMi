package io.legado.app.model

import android.graphics.BitmapFactory
import io.legado.app.data.entities.Book
import kotlinx.coroutines.runBlocking
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.decodeBase64
import org.junit.Assert.*
import org.junit.Test
import splitties.init.appCtx
import java.io.File

/** Exercises PNG ownership and regeneration with real Android renderers, not mocked bitmap APIs. */
class ReaderImagePreviewSnapshotTest {
    private fun snapshot(src: String, check: (android.graphics.Bitmap) -> Unit) = runBlocking {
        val destination = File.createTempFile("reader-preview-test-", ".png", appCtx.cacheDir)
        try {
            assertTrue(ImageProvider.writePreviewSnapshot(null, src, destination))
            val decoded = BitmapFactory.decodeFile(destination.path)
            assertNotNull(decoded)
            try { check(decoded!!) } finally { decoded?.recycle() }
        } finally { destination.delete() }
    }

    @Test fun svgIsRasterizedAfterEvictionAndClickOptionsAreInert() {
        val svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"40\" height=\"80\"><rect width=\"40\" height=\"80\" fill=\"#ff0000\"/></svg>"
        val src = "data:image/svg+xml;base64,${svg.encodeUtf8().base64()},{\"click\":\"throw new Error('must not execute')\"}"
        repeat(2) {
            ImageProvider.clear()
            snapshot(src) { bitmap ->
                assertEquals(40, bitmap.width)
                assertEquals(80, bitmap.height)
                assertEquals(android.graphics.Color.RED, bitmap.getPixel(20, 40))
            }
        }
    }

    @Test fun virtualBubblesAreRegeneratedWithoutCachedPageBitmaps() {
        listOf("bubble://paragraph?num=12", "dp:12,{\"click\":\"throw new Error()\"}").forEach { src ->
            ImageProvider.clear()
            snapshot(src) { bitmap -> assertTrue(bitmap.width > 0 && bitmap.height > 0) }
        }
    }

    @Test fun nativeCardUsesTallPreviewBudgetAndKeepsCompleteLayout() {
        val text = (1..40).joinToString("\n") { "完整评论第${it}行" }
        val json = "{\"v\":1,\"kind\":\"godReview\",\"text\":\"${text.replace("\n", "\\n")}\",\"paragraphId\":\"1\"}"
        val src = "native://review,{\"nativeCard\":\"${json.encodeUtf8().base64()}\",\"click\":\"throw new Error()\"}"
        ImageProvider.clear()
        snapshot(src) { bitmap ->
            assertEquals(1080, bitmap.width)
            assertTrue("Tall card must not use the reader page height", bitmap.height > 512)
        }
    }

    @Test fun legacySvgCardPreviewFollowsConversionSetting() {
        val settings = io.legado.app.help.config.NativeReviewCardSettings
        val before = settings.current()
        val svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"40\" height=\"80\"><rect width=\"40\" height=\"80\" fill=\"#ff0000\"/></svg>"
        val json = "{\"v\":1,\"kind\":\"godReview\",\"text\":\"原生换行评论\",\"paragraphId\":\"1\"}"
        val src = "data:image/svg+xml;base64,${svg.encodeUtf8().base64()},{\"style\":\"full\",\"nativeCard\":\"${json.encodeUtf8().base64()}\"}"
        try {
            for (convert in listOf(false, true, false)) {
                val current = settings.current()
                check(settings.apply(current.revision, current.copy(
                    convertLegacySvg = convert, showTypes = current.showTypes + "godReview",
                )) is io.legado.app.help.config.NativeReviewCardSettings.ApplyResult.Success)
                ImageProvider.clear()
                snapshot(src) { bitmap ->
                    if (convert) {
                        assertEquals(1080, bitmap.width)
                    } else {
                        assertEquals(40, bitmap.width)
                        assertEquals(80, bitmap.height)
                        assertEquals(android.graphics.Color.RED, bitmap.getPixel(20, 40))
                    }
                }
            }
        } finally {
            check(settings.apply(settings.current().revision, before) is
                io.legado.app.help.config.NativeReviewCardSettings.ApplyResult.Success)
        }
    }

    @Test fun originalGifIsBorrowedUnmodified() = runBlocking {
        val book = Book(bookUrl = "preview-regression", name = "preview-regression")
        val src = "https://example.invalid/preview-regression.gif"
        val original = io.legado.app.help.book.BookHelp.getImage(book, src)
        original.parentFile?.mkdirs()
        val existed = original.exists()
        val previous = if (existed) original.readBytes() else null
        val bytes = "R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7".decodeBase64()!!.toByteArray()
        try {
            original.writeBytes(bytes)
            assertEquals(original, ImageProvider.previewFile(book, src))
            assertArrayEquals(bytes, original.readBytes())
        } finally {
            if (previous != null) original.writeBytes(previous) else original.delete()
        }
    }
}
