package io.legado.app.web

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream

class RequestBodyReaderTest {
    @Test
    fun rejectsInvalidAndOversizedLengthsBeforeReading() {
        val unreadable = object : InputStream() {
            override fun read(): Int = error("must reject before reading")
        }
        listOf("-1", "+1", "abc", "2147483647", "999999999999999999999", "33554433").forEach {
            assertThrows(RequestBodyException::class.java) { RequestBodyReader.read(it, unreadable) }
        }
    }

    @Test
    fun readsJsonAcrossPartialReadsAndPreservesUtf8() {
        val json = "{\"key\":\"阅读\\\"\\\\\"}"
        val bytes = json.toByteArray()
        val stream = object : ByteArrayInputStream(bytes) {
            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, minOf(len, 2))
        }
        assertEquals(json, RequestBodyReader.read(bytes.size.toString(), stream))
        assertNull(RequestBodyReader.read(null, stream))
        assertNull(RequestBodyReader.read("0", stream))
    }

    @Test
    fun rejectsTruncatedBody() {
        val error = assertThrows(RequestBodyException::class.java) {
            RequestBodyReader.read("10", ByteArrayInputStream(byteArrayOf(1)))
        }
        assertFalse(error.tooLarge)
        assertEquals("Incomplete request body", error.message)
    }
}
