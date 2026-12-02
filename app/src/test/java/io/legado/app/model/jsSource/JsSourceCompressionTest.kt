package io.legado.app.model.jsSource

import cn.hutool.core.codec.Base64
import io.legado.app.data.entities.BookSource
import io.mockk.mockk
import java.io.ByteArrayOutputStream
import java.util.zip.DeflaterOutputStream
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class JsSourceCompressionTest {
    private val engine = JsSourceEngine(mockk<BookSource>(relaxed = true))

    @Test
    fun `plain gzip and zlib preserve unicode and empty input`() {
        val text = "正文 🌙 \"quoted\"\nnext"
        assertEquals(text, engine.decompressBase64ToUtf8(Base64.encode(text)))
        assertEquals(text, engine.decompressBase64ToUtf8(compress(text.toByteArray(), true)))
        assertEquals(text, engine.decompressBase64ToUtf8(compress(text.toByteArray(), false)))
        assertEquals("", engine.decompressBase64ToUtf8(""))
    }

    @Test
    fun `gzip and zlib reject data one byte above expanded budget`() {
        val expanded = ByteArray(8 * 1024 * 1024 + 1) { 65 }
        for (gzip in listOf(true, false)) {
            val encoded = compress(expanded, gzip)
            assertThrows(IllegalArgumentException::class.java) {
                engine.decompressBase64ToUtf8(encoded)
            }
        }
    }

    @Test
    fun `exact expanded budget remains supported`() {
        val expanded = ByteArray(8 * 1024 * 1024) { 65 }
        assertEquals(expanded.size, engine.decompressBase64ToUtf8(compress(expanded, true)).length)
    }

    @Test
    fun `oversized base64 is rejected before decoding`() {
        assertThrows(IllegalArgumentException::class.java) {
            engine.decompressBase64ToUtf8("A".repeat(((8 * 1024 * 1024 + 2) / 3) * 4 + 1))
        }
    }

    @Test
    fun `cancelled source job stops decompression`() {
        val job = Job().apply { cancel() }
        val cancelledEngine = JsSourceEngine(mockk<BookSource>(relaxed = true), job)
        assertThrows(CancellationException::class.java) {
            cancelledEngine.decompressBase64ToUtf8(compress(ByteArray(64 * 1024) { 65 }, true))
        }
    }

    @Test
    fun `corrupt compressed input fails instead of returning partial text`() {
        assertThrows(java.io.IOException::class.java) {
            engine.decompressBase64ToUtf8(Base64.encode(byteArrayOf(0x1f, 0x8b.toByte(), 0)))
        }
    }

    private fun compress(bytes: ByteArray, gzip: Boolean): String {
        val output = ByteArrayOutputStream()
        val stream = if (gzip) GZIPOutputStream(output) else DeflaterOutputStream(output)
        stream.use { it.write(bytes) }
        return Base64.encode(output.toByteArray())
    }
}
