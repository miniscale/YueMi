package io.legado.app.ui.debug

import java.text.ParseException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class DebugToolsRegressionTest {
    @Test
    fun `empty body still builds a POST request`() {
        val request = Request.Builder().url("https://example.org")
            .debugHttpMethod(1, "").build()
        assertEquals("POST", request.method)
        assertEquals(0L, request.body!!.contentLength())
        assertEquals("GET", Request.Builder().url("https://example.org")
            .debugHttpMethod(0, "ignored").build().method)
    }

    @Test
    fun `unsupported curl flag never swallows following URL`() {
        val parsed = parseCurlCommand("curl -k https://example.org")
        assertEquals("https://example.org", parsed.url)
        assertTrue(parsed.errors.any { it.contains("-k") })
        val normal = parseCurlCommand("curl -X POST -d payload https://example.org")
        assertEquals("POST", normal.method)
        assertEquals("payload", normal.body)
        assertTrue(normal.errors.isEmpty())
    }

    @Test
    fun `date parsing rejects invalid dates and trailing garbage`() {
        val format = "yyyy-MM-dd HH:mm:ss"
        for (input in listOf("2025-02-29 12:00:00", "2024-04-31 12:00:00",
            "2024-01-01 24:00:00", "2024-01-01 12:00:00garbage")) {
            try {
                parseDebugDate(input, format)
                fail("Accepted invalid date: $input")
            } catch (_: ParseException) {
                // Expected: no rollover or partial parse.
            }
        }
        assertEquals(parseDebugDate("2024-02-29 12:00:00", format),
            parseDebugDate(" 2024-02-29 12:00:00 ", format))
    }

    @Test
    fun `hex decoding rejects odd digits instead of silently losing data`() {
        for (input in listOf("f", "414", "4g", "-1")) {
            try {
                hexToBytes(input)
                fail("Accepted invalid hex: $input")
            } catch (_: IllegalArgumentException) {
                // Expected: complete unsigned byte pairs only.
            }
        }
        assertArrayEquals(byteArrayOf(0x41, 0x42, 0xff.toByte()), hexToBytes("41 42 ff"))
        assertArrayEquals(byteArrayOf(), hexToBytes(""))
    }

    @Test
    fun `stopped ping cannot publish or finish over a new session`() = runTest {
        val session = PingTaskSession()
        val releaseOldCall = CompletableDeferred<Unit>()
        val published = mutableListOf<String>()
        var oldFinallyWasCurrent = true
        session.launch(this) {
            try {
                withContext(NonCancellable) { releaseOldCall.await() }
                ensureActive()
                published.add("old")
            } finally {
                oldFinallyWasCurrent = session.isCurrent(coroutineContext)
            }
        }
        runCurrent()
        session.cancel()
        session.launch(this) {
            published.add("new")
            releaseOldCall.await()
        }
        runCurrent()
        releaseOldCall.complete(Unit)
        runCurrent()
        assertEquals(listOf("new"), published)
        assertFalse(oldFinallyWasCurrent)
    }
}
