package io.legado.app.help.http

import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class DebugResponseStoreTest {
    @After
    fun tearDown() = DebugResponseStore.clear()

    @Test
    fun captureDoesNotReadAheadAndPreservesOriginalBytes() {
        val bytes = "原始 response\u0000".toByteArray()
        val original = CountingBody(bytes)
        val captured = DebugResponseStore.capture("id", original)
        assertEquals(0, original.reads)
        assertEquals("", DebugResponseStore.snapshot("id")!!.text)
        assertFalse(DebugResponseStore.snapshot("id")!!.complete)
        assertArrayEquals(bytes, captured.bytes())
        val snapshot = DebugResponseStore.snapshot("id")!!
        assertEquals(String(bytes), snapshot.text)
        assertTrue(snapshot.complete)
        assertFalse(snapshot.truncated)
        assertTrue(original.closed)
    }

    @Test
    fun largeResponseKeepsOnlyPrefixWithoutChangingBusinessBytes() {
        val bytes = ByteArray(100_000) { (it % 26 + 65).toByte() }
        val captured = DebugResponseStore.capture("id", CountingBody(bytes))
        assertArrayEquals(bytes, captured.bytes())
        val snapshot = DebugResponseStore.snapshot("id")!!
        assertEquals(64 * 1024, snapshot.text.toByteArray().size)
        assertEquals(String(bytes.copyOf(64 * 1024)), snapshot.text)
        assertTrue(snapshot.truncated)
        assertTrue(snapshot.complete)
    }

    @Test
    fun evictionAndClearCannotBeUndoneByOldReaders() {
        val old = DebugResponseStore.capture("old", CountingBody("old".toByteArray()))
        repeat(16) { DebugResponseStore.capture("id$it", CountingBody(byteArrayOf(1))) }
        assertNull(DebugResponseStore.snapshot("old"))
        assertEquals("old", old.string())
        assertNull(DebugResponseStore.snapshot("old"))
        val active = DebugResponseStore.capture("active", CountingBody("active".toByteArray()))
        DebugResponseStore.clear()
        assertEquals("active", active.string())
        assertNull(DebugResponseStore.snapshot("active"))
    }

    @Test
    fun reusedIdDoesNotAcceptWritesFromOlderToken() {
        val old = DebugResponseStore.capture("id", CountingBody("old".toByteArray()))
        val current = DebugResponseStore.capture("id", CountingBody("new".toByteArray()))
        old.string()
        assertEquals("", DebugResponseStore.snapshot("id")!!.text)
        current.string()
        assertEquals("new", DebugResponseStore.snapshot("id")!!.text)
    }

    @Test
    fun binarySseAndMissingMimeAreNotWrappedOrRetained() {
        for (mime in listOf("image/png", "application/octet-stream", "text/event-stream", null)) {
            val body = CountingBody(byteArrayOf(1), mime)
            assertSame(body, DebugResponseStore.capture("id", body))
            assertNull(DebugResponseStore.snapshot("id"))
            assertEquals(0, body.reads)
        }
    }

    @Test
    fun closeDoesNotDrainAndReadFailureIsUnchanged() {
        val original = CountingBody("body".toByteArray())
        DebugResponseStore.capture("id", original).close()
        assertEquals(0, original.reads)
        assertTrue(original.closed)
        assertFalse(DebugResponseStore.snapshot("id")!!.complete)
        val failure = IOException("original read failure")
        val failing = object : ResponseBody() {
            override fun contentType() = "text/plain".toMediaType()
            override fun contentLength() = -1L
            private val source = object : ForwardingSource(Buffer()) {
                override fun read(sink: Buffer, byteCount: Long): Long = throw failure
            }.buffer()
            override fun source() = source
        }
        val captured = DebugResponseStore.capture("failure", failing)
        assertSame(failure, assertThrows(IOException::class.java) { captured.string() })
    }

    @Test
    fun charsetAndFallbackAreDecodedOnlyBySnapshot() {
        val text = "响应内容"
        val bytes = text.toByteArray(charset("GBK"))
        DebugResponseStore.capture("gbk", bytes.toResponseBody("text/html; charset=GBK".toMediaType())).bytes()
        assertEquals(text, DebugResponseStore.snapshot("gbk")!!.text)
        DebugResponseStore.capture("fallback", text.toByteArray().toResponseBody(
            "application/json; charset=not-real".toMediaType()
        )).bytes()
        assertEquals(text, DebugResponseStore.snapshot("fallback")!!.text)
    }

    @Test
    fun emptyResponseAndExactLimitAreNotTruncated() {
        DebugResponseStore.capture("empty", CountingBody(byteArrayOf())).bytes()
        assertEquals("", DebugResponseStore.snapshot("empty")!!.text)
        assertTrue(DebugResponseStore.snapshot("empty")!!.complete)
        DebugResponseStore.capture("exact", CountingBody(ByteArray(64 * 1024) { 65 })).bytes()
        assertFalse(DebugResponseStore.snapshot("exact")!!.truncated)
    }

    @Test
    fun bomOverridesWrongDeclaredCharsetLikeBusinessBodyString() {
        val text = "响应内容"
        val cases = listOf(
            byteArrayOf(0xef.toByte(), 0xbb.toByte(), 0xbf.toByte()) to Charsets.UTF_8,
            byteArrayOf(0xfe.toByte(), 0xff.toByte()) to Charsets.UTF_16BE,
            byteArrayOf(0xff.toByte(), 0xfe.toByte()) to Charsets.UTF_16LE,
            byteArrayOf(0, 0, 0xfe.toByte(), 0xff.toByte()) to charset("UTF-32BE"),
            byteArrayOf(0xff.toByte(), 0xfe.toByte(), 0, 0) to charset("UTF-32LE")
        )
        for ((index, case) in cases.withIndex()) {
            val bytes = case.first + text.toByteArray(case.second)
            val mime = "text/plain; charset=ISO-8859-1".toMediaType()
            val expected = bytes.toResponseBody(mime).string()
            assertEquals(text, expected)
            DebugResponseStore.capture("bom$index", bytes.toResponseBody(mime)).bytes()
            assertEquals(expected, DebugResponseStore.snapshot("bom$index")!!.text)
        }
    }

    @Test
    fun staleGenerationCannotRegisterButFreshRequestsCan() {
        val ticket = DebugResponseStore.generationTicket()
        DebugResponseStore.clear()
        val old = CountingBody("old".toByteArray())
        assertSame(old, DebugResponseStore.capture("old", old, ticket))
        assertNull(DebugResponseStore.snapshot("old"))
        DebugResponseStore.capture("new", CountingBody("new".toByteArray())).bytes()
        assertEquals("new", DebugResponseStore.snapshot("new")!!.text)
    }

    @Test
    fun invalidatedReadersDoNotWaitForStoreMonitor() {
        for (mode in listOf("clear", "evict", "replace")) {
            DebugResponseStore.clear()
            val body = DebugResponseStore.capture("id", CountingBody(ByteArray(24 * 1024) { 65 }))
            when (mode) {
                "clear" -> DebugResponseStore.clear()
                "evict" -> repeat(16) {
                    DebugResponseStore.capture("new$it", CountingBody(byteArrayOf(66)))
                }
                "replace" -> DebugResponseStore.capture("id", CountingBody(byteArrayOf(66)))
            }
            body.use {
                assertReadWithoutStoreMonitor(body)
                assertReadWithoutStoreMonitor(body)
            }
            if (mode == "replace") assertEquals("", DebugResponseStore.snapshot("id")!!.text)
            else assertNull(DebugResponseStore.snapshot("id"))
        }
    }

    @Test
    fun saturatedReadersSkipMonitorAndStillPublishKnownLengthCompletion() {
        val body = DebugResponseStore.capture("id", CountingBody(ByteArray(12 * 8192) { 65 }))
        body.use {
            repeat(8) { assertEquals(8192L, body.source().read(Buffer(), 8192)) }
            assertFalse(DebugResponseStore.snapshot("id")!!.truncated)
            assertFalse(DebugResponseStore.snapshot("id")!!.complete)
            // The first byte beyond the limit must publish truncated before taking the fast path.
            assertEquals(8192L, body.source().read(Buffer(), 8192))
            assertTrue(DebugResponseStore.snapshot("id")!!.truncated)
            assertReadWithoutStoreMonitor(body)
            assertReadWithoutStoreMonitor(body)
            assertFalse(DebugResponseStore.snapshot("id")!!.complete)
            assertEquals(8192L, body.source().read(Buffer(), 8192))
            assertTrue(DebugResponseStore.snapshot("id")!!.complete)
        }
    }

    @Test
    fun saturatedUnknownLengthReaderPublishesEofAndEarlyClose() {
        for (earlyClose in listOf(false, true)) {
            val body = DebugResponseStore.capture("id", CountingBody(
                ByteArray(11 * 8192) { 65 }, declaredLength = -1L
            ))
            repeat(9) { assertEquals(8192L, body.source().read(Buffer(), 8192)) }
            assertReadWithoutStoreMonitor(body)
            assertFalse(DebugResponseStore.snapshot("id")!!.complete)
            if (!earlyClose) {
                assertReadWithoutStoreMonitor(body)
                assertEquals(-1L, body.source().read(Buffer(), 8192))
            }
            body.close()
            val snapshot = DebugResponseStore.snapshot("id")!!
            assertEquals(!earlyClose, snapshot.complete)
            assertTrue(snapshot.truncated)
            assertEquals(65536, snapshot.text.length)
        }
    }

    /** Hold the exact production monitor while another thread performs a non-EOF read. */
    private fun assertReadWithoutStoreMonitor(body: ResponseBody) {
        val field = DebugResponseStore::class.java.getDeclaredField("entries")
        field.isAccessible = true
        val monitor = field.get(DebugResponseStore)
        val executor = Executors.newSingleThreadExecutor()
        try {
            synchronized(monitor) {
                val read = executor.submit<Long> { body.source().read(Buffer(), 8192) }
                assertEquals(8192L, read.get(2, TimeUnit.SECONDS))
            }
        } finally {
            executor.shutdown()
            assertTrue(executor.awaitTermination(2, TimeUnit.SECONDS))
        }
    }

    private class CountingBody(
        bytes: ByteArray,
        mime: String? = "text/plain",
        declaredLength: Long = bytes.size.toLong()
    ) : ResponseBody() {
        var reads = 0
        var closed = false
        private val type = mime?.toMediaType()
        private val length = declaredLength
        private val source = object : ForwardingSource(Buffer().write(bytes)) {
            override fun read(sink: Buffer, byteCount: Long): Long {
                reads++
                return super.read(sink, byteCount)
            }
            override fun close() {
                closed = true
                super.close()
            }
        }.buffer()
        override fun contentType(): MediaType? = type
        override fun contentLength() = length
        override fun source() = source
    }
}
