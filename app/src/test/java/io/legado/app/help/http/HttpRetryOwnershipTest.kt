package io.legado.app.help.http

import kotlinx.coroutines.test.runTest
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class HttpRetryOwnershipTest {
    private class TrackingBody : ResponseBody() {
        var closed = false
        private val source = object : Source {
            override fun read(sink: Buffer, byteCount: Long): Long = -1
            override fun timeout() = Timeout.NONE
            override fun close() { closed = true }
        }.buffer()
        override fun source(): BufferedSource = source
        override fun contentType(): MediaType? = null
        override fun contentLength() = 0L
    }

    @Test fun closesIntermediateFailuresBeforeNextCallAndLeavesFinalResponseOwnedByCaller() = runTest {
        for (lastCode in listOf(200, 503)) {
            val bodies = mutableListOf<TrackingBody>()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                bodies.lastOrNull()?.let { assertTrue("previous response still open at retry", it.closed) }
                val body = TrackingBody().also { bodies += it }
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(if (bodies.size == 3) lastCode else 503).message("test").body(body).build()
            }.build()
            val result = client.newCallResponse(retry = 2) { url("https://example.com/") }
            assertEquals(3, bodies.size)
            assertFalse(bodies.last().closed)
            result.close()
            assertTrue(bodies.last().closed)
        }
    }

    @Test fun previousFailureIsClosedEvenWhenNextCallThrows() = runTest {
        val body = TrackingBody()
        var calls = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            if (++calls == 2) throw IOException("next call failed")
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(503).message("test").body(body).build()
        }.build()
        val failure = runCatching { client.newCallResponse(retry = 1) { url("https://example.com/") } }
        assertEquals("next call failed", failure.exceptionOrNull()?.message)
        assertTrue(body.closed)
    }

    @Test fun invalidManualRedirectClosesResponseBeforePropagatingFailure() = runTest {
        val body = TrackingBody()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(307)
                .message("test").header("Location", "http://[").body(body).build()
        }.build()
        val failure = runCatching {
            client.newCallResponse(retry = 0) { url("https://example.com/start") }
        }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertTrue(body.closed)
    }

    @Test fun manualRedirectResolvesRelativeUrlKeepsBodyAndUsesActualResponseRequest() = runTest {
        for (code in listOf(307, 308)) {
            val bodies = mutableListOf<TrackingBody>()
            val sent = mutableListOf<Request>()
            val payload = "payload".toRequestBody()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                sent += chain.request()
                val body = TrackingBody().also { bodies += it }
                Response.Builder().request(chain.request().newBuilder().url("https://actual.example/dir/start").build())
                    .protocol(Protocol.HTTP_1_1).code(if (sent.size == 1) code else 200).message("test")
                    .apply { if (sent.size == 1) header("Location", "../target") }.body(body).build()
            }.build()
            client.newCallResponse {
                url("https://actual.example/start"); post(payload); header("Authorization", "secret")
            }.use {
                assertEquals("https://actual.example/target", sent[1].url.toString())
                assertSame(payload, sent[1].body)
                assertEquals("secret", sent[1].header("Authorization"))
                assertTrue(bodies.first().closed)
                assertFalse(bodies.last().closed)
            }
        }
    }

    @Test fun manualRedirectDropsCrossOriginCredentialsAndClosesRedirectedFailureBeforeRetry() = runTest {
        for (code in listOf(307, 308)) {
            val bodies = mutableListOf<TrackingBody>()
            var calls = 0
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                bodies.lastOrNull()?.let { assertTrue(it.closed) }
                calls++
                if (calls > 1) {
                    assertNull(chain.request().header("Authorization"))
                    assertNull(chain.request().header("Cookie"))
                    assertNull(chain.request().header("Proxy-Authorization"))
                }
                val body = TrackingBody().also { bodies += it }
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(if (calls == 1) code else if (calls == 2) 503 else 200).message("test")
                    .apply { if (calls == 1) header("Location", "https://other.example/target") }
                    .body(body).build()
            }.build()
            client.newCallResponse(retry = 1) {
                url("https://example.com/start"); header("Authorization", "secret")
                header("Cookie", "sid=secret"); header("Proxy-Authorization", "secret")
            }.use { assertEquals(3, calls); assertFalse(bodies.last().closed) }
        }
    }
}
