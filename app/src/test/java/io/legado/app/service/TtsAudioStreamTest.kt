package io.legado.app.service

import io.legado.app.exception.NoStackTraceException
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

class TtsAudioStreamTest {
    @Test
    fun emptyBodyIsRejectedAndClosed() {
        var closed = false
        val input = object : ByteArrayInputStream(byteArrayOf()) {
            override fun close() { closed = true }
        }
        val failure = runCatching { requireTtsAudioStream(input) }.exceptionOrNull()
        assertTrue(failure is NoStackTraceException)
        assertTrue(closed)
    }

    @Test
    fun binaryFirstByteIsPreservedAndCallerOwnsSuccessfulStream() {
        val bytes = byteArrayOf(0, -1, 0x49, 0x44, 0x33)
        var closed = false
        val input = object : ByteArrayInputStream(bytes) {
            // available 为零不能用于判断网络流是否已经 EOF。
            override fun available() = 0
            override fun close() { closed = true }
        }
        val audio = requireTtsAudioStream(input)
        assertFalse(closed)
        audio.use { assertArrayEquals(bytes, it.readBytes()) }
        assertTrue(closed)
    }

    @Test
    fun unknownLengthEmptyStreamIsRejected() {
        var closed = false
        val input = object : InputStream() {
            override fun read() = -1
            override fun close() { closed = true }
        }
        assertTrue(runCatching { requireTtsAudioStream(input) }.exceptionOrNull() is NoStackTraceException)
        assertTrue(closed)
    }

    @Test
    fun readFailureIsPreservedWhenClosingAlsoFails() {
        val readFailure = IOException("read failed")
        val closeFailure = IOException("close failed")
        val input = object : InputStream() {
            override fun read(): Int = throw readFailure
            override fun close(): Unit = throw closeFailure
        }
        val failure = runCatching { requireTtsAudioStream(input) }.exceptionOrNull()
        assertSame(readFailure, failure)
        assertArrayEquals(arrayOf(closeFailure), failure!!.suppressed)
    }
}
