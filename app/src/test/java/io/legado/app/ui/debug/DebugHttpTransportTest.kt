package io.legado.app.ui.debug

import io.legado.app.help.http.UrlRecordInterceptor
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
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
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.zip.GZIPOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class DebugHttpTransportTest {
    @Test
    fun debugClientRecordsRequestsWithoutInheritingAppCookiesOrProxy() {
        val client = createDebugHttpClient()
        assertEquals(listOf(UrlRecordInterceptor), client.interceptors)
        assertSame(CookieJar.NO_COOKIES, client.cookieJar)
        assertNull(client.proxy)
    }

    @Test
    fun httpSnapshotKeepsRequestAndSourceFromTheSameInputs() {
        var url = "https://example.org/first"
        var ua = "first-agent"
        val snapshot = HttpDebugRequestSnapshot(url, 1, "X-Test: first", "", ua)
        url = "https://example.org/second"
        ua = "second-agent"
        val request = snapshot.buildRequest()
        assertEquals("https://example.org/first", request.url.toString())
        assertEquals("POST", request.method)
        assertEquals(0L, request.body!!.contentLength())
        assertEquals("first-agent", request.header("User-Agent"))
        assertTrue(snapshot.requestSource().contains("first-agent"))
        assertFalse(snapshot.requestSource().contains(url))
        assertFalse(snapshot.requestSource().contains(ua))
    }

    @Test
    fun successAndHttpErrorBothReturnPreviewAndCloseBody() = runTest {
        for (code in listOf(200, 503)) {
            val call = ManualCall()
            val body = TrackingBody("hello".toByteArray())
            val result = async { call.awaitDebugPreview() }
            runCurrent()
            call.respond(body, code)
            val response = result.await().response
            assertEquals(code, response.code())
            assertEquals("hello", response.body)
            assertTrue(body.closed)
        }
    }

    @Test
    fun exactLimitIsNotTruncatedAndUnknownLengthLargeBodyIsBounded() = runTest {
        for (size in listOf(MAX_DEBUG_RESPONSE_BYTES, MAX_DEBUG_RESPONSE_BYTES + 8192)) {
            val call = ManualCall()
            val body = TrackingBody(ByteArray(size) { 'a'.code.toByte() })
            val result = async { call.awaitDebugPreview() }
            runCurrent()
            call.respond(body)
            val preview = result.await()
            val text = preview.response.body!!
            assertEquals(minOf(size, MAX_DEBUG_RESPONSE_BYTES).toLong(), preview.byteCount)
            assertEquals(size > MAX_DEBUG_RESPONSE_BYTES, preview.truncated)
            assertEquals(size > MAX_DEBUG_RESPONSE_BYTES, text.contains(DEBUG_RESPONSE_TRUNCATED))
            assertTrue(text.startsWith("a".repeat(MAX_DEBUG_RESPONSE_BYTES)))
            assertTrue(body.readBytes <= MAX_DEBUG_RESPONSE_BYTES + 8192L)
            assertTrue(body.closed)
        }
    }

    @Test
    fun responseHeaderCharsetAndUtf8BomArePreserved() = runTest {
        for ((bytes, mediaType, expected) in listOf(
            Triple(byteArrayOf(0xef.toByte(), 0xbb.toByte(), 0xbf.toByte()) + "正文".toByteArray(), null, "正文"),
            Triple("中文".toByteArray(charset("GBK")), "text/plain; charset=GBK".toMediaType(), "中文"),
        )) {
            val call = ManualCall()
            val body = TrackingBody(bytes, mediaType)
            val result = async { call.awaitDebugPreview() }
            runCurrent()
            call.respond(body)
            assertEquals(expected, result.await().response.body)
            assertTrue(body.closed)
        }
    }

    @Test
    fun networkFailurePropagates() = runTest {
        val call = ManualCall()
        val expected = IOException("network failed")
        val result = async { runCatching { call.awaitDebugPreview() } }
        runCurrent()
        call.callback.onFailure(call, expected)
        val actual = result.await().exceptionOrNull()
        assertTrue(actual is IOException)
        assertEquals(expected.message, actual?.message)
    }

    @Test
    fun readFailureClosesBodyAndPropagates() = runTest {
        val call = ManualCall()
        val body = TrackingBody(byteArrayOf(), failure = IOException("read failed"))
        val result = async { runCatching { call.awaitDebugPreview() } }
        runCurrent()
        call.respond(body)
        assertEquals("read failed", result.await().exceptionOrNull()?.message)
        assertTrue(body.closed)
    }

    @Test
    fun cancelBeforeHeadersCancelsCallAndClosesLateResponse() = runTest {
        val call = ManualCall()
        val result = async { call.awaitDebugPreview() }
        runCurrent()
        result.cancel()
        val body = TrackingBody("late".toByteArray())
        call.respond(body)
        result.join()
        assertTrue(call.cancelled)
        assertTrue(result.isCancelled)
        assertTrue(body.closed)
        assertEquals(0L, body.readBytes)
    }

    @Test
    fun cancelDuringBodyReadStillCancelsCallAndClosesResponse() = runTest {
        val reading = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val finished = CompletableDeferred<Unit>()
        val call = ManualCall { cancelled.countDown() }
        val body = TrackingBody(byteArrayOf(), beforeRead = {
            reading.countDown()
            check(cancelled.await(5, TimeUnit.SECONDS))
            throw IOException("cancelled while reading")
        })
        val result = async { call.awaitDebugPreview() }
        runCurrent()
        thread(isDaemon = true, name = "debug-preview-test") {
            try { call.respond(body) } finally { finished.complete(Unit) }
        }
        assertTrue(reading.await(5, TimeUnit.SECONDS))
        result.cancel()
        finished.await()
        try { result.await(); fail("Expected cancellation") } catch (_: CancellationException) { }
        assertTrue(call.cancelled)
        assertTrue(body.closed)
    }

    @Test
    fun actualHttpAndCurlEntryPointsUseThePreviewTransport() = runTest {
        val calls = mutableListOf<ManualCall>()
        val factory = object : Call.Factory {
            override fun newCall(request: Request): Call = ManualCall(request).also { calls += it }
        }
        val http = async {
            HttpDebugRequestSnapshot("https://example.org/http", 1, "X-Test: yes", "", "agent")
                .execute(factory)
        }
        runCurrent()
        assertEquals("POST", calls[0].request().method)
        assertEquals("yes", calls[0].request().header("X-Test"))
        val firstBody = TrackingBody("http".toByteArray())
        calls[0].respond(firstBody)
        assertEquals("http", http.await().response.body)
        assertTrue(firstBody.closed)

        val curl = async {
            executeCurlRequest(factory, parseCurlCommand("curl -X PUT -d data https://example.org/curl"))
        }
        runCurrent()
        assertEquals("PUT", calls[1].request().method)
        val secondBody = TrackingBody("curl".toByteArray())
        calls[1].respond(secondBody, 400)
        assertEquals(400, curl.await().response.code())
        assertTrue(secondBody.closed)
    }

    @Test
    fun clearAndRestartCannotBeOverwrittenByOldSuccessFailureOrFinally() = runTest {
        for (lateFailure in listOf(false, true)) {
            val session = PingTaskSession()
            var loading = true
            var bodyText = ""
            val errors = mutableListOf<String>()
            val old = ManualCall()
            session.launch(this) {
                try {
                    val preview = old.awaitDebugPreview()
                    if (session.isCurrent(coroutineContext)) bodyText = preview.response.body.orEmpty()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (session.isCurrent(coroutineContext)) errors += e.message.orEmpty()
                } finally {
                    if (session.isCurrent(coroutineContext)) loading = false
                }
            }
            runCurrent()
            session.cancel()
            bodyText = ""
            val current = ManualCall()
            session.launch(this) {
                try {
                    val preview = current.awaitDebugPreview()
                    if (session.isCurrent(coroutineContext)) bodyText = preview.response.body.orEmpty()
                } finally {
                    if (session.isCurrent(coroutineContext)) loading = false
                }
            }
            runCurrent()
            if (lateFailure) old.callback.onFailure(old, IOException("old error"))
            else old.respond(TrackingBody("old success".toByteArray()))
            runCurrent()
            assertTrue(old.cancelled)
            assertTrue(loading)
            assertEquals("", bodyText)
            assertTrue(errors.isEmpty())
            current.respond(TrackingBody("new success".toByteArray()))
            runCurrent()
            assertEquals("new success", bodyText)
            assertFalse(loading)
        }
    }

    @Test
    fun compressedCurlUsesRealOkHttpGzipAndPreservesExplicitEncoding() = runTest {
        // Stub only diagnostics: requests still traverse OkHttp's real bridge and network.
        mockkObject(UrlRecordInterceptor)
        every { UrlRecordInterceptor.intercept(any()) } answers {
            val chain = firstArg<Interceptor.Chain>()
            chain.proceed(chain.request())
        }
        try {
            for (explicitHeader in listOf(false, true)) {
                val expectedText = "gzip 正文"
                val plainBytes = expectedText.toByteArray()
                val encodedBytes = ByteArrayOutputStream().apply {
                    GZIPOutputStream(this).use { it.write(plainBytes) }
                }.toByteArray()
                val receivedEncoding = CompletableDeferred<String?>()
                val served = CompletableDeferred<Unit>()
                ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
                    server.soTimeout = 5000
                    thread(isDaemon = true, name = "debug-curl-gzip-test") {
                        try {
                            server.accept().use { socket ->
                                socket.soTimeout = 5000
                                val reader = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
                                check(reader.readLine() != null)
                                var encoding: String? = null
                                while (true) {
                                    val line = reader.readLine() ?: break
                                    if (line.isEmpty()) break
                                    if (line.startsWith("Accept-Encoding:", ignoreCase = true)) {
                                        encoding = line.substringAfter(':').trim()
                                    }
                                }
                                receivedEncoding.complete(encoding)
                                val payload = if (explicitHeader) plainBytes else encodedBytes
                                val compression = if (explicitHeader) "" else "Content-Encoding: gzip\r\n"
                                val header = "HTTP/1.1 200 OK\r\nContent-Type: text/plain; charset=UTF-8\r\n" +
                                    compression + "Content-Length: ${payload.size}\r\nConnection: close\r\n\r\n"
                                socket.getOutputStream().apply {
                                    write(header.toByteArray(Charsets.US_ASCII))
                                    write(payload)
                                    flush()
                                }
                            }
                            served.complete(Unit)
                        } catch (e: Exception) {
                            receivedEncoding.completeExceptionally(e)
                            served.completeExceptionally(e)
                        }
                    }
                    val header = if (explicitHeader) "-H 'Accept-Encoding: identity'" else ""
                    val parsed = parseCurlCommand("curl --compressed $header http://127.0.0.1:${server.localPort}/")
                    val client = createDebugHttpClient()
                    try {
                        val preview = executeCurlRequest(client, parsed)
                        assertEquals(if (explicitHeader) "identity" else "gzip", receivedEncoding.await())
                        assertEquals(expectedText, preview.response.body)
                        assertEquals(plainBytes.size.toLong(), preview.byteCount)
                        assertNull(preview.response.raw.header("Content-Encoding"))
                        assertFalse(preview.truncated)
                        served.await()
                    } finally {
                        client.dispatcher.executorService.shutdown()
                        client.connectionPool.evictAll()
                    }
                }
            }
            verify(exactly = 2) { UrlRecordInterceptor.intercept(any()) }
        } finally {
            unmockkObject(UrlRecordInterceptor)
        }
    }

    // Delegate unused APIs such as Call.tag; transport behavior stays explicit below.
    private class ManualCall(
        private val requestValue: Request = Request.Builder().url("https://example.org/").build(),
        private val onCancel: () -> Unit = {},
    ) : Call by mockk<Call>() {
        lateinit var callback: Callback
        @Volatile var cancelled = false
        private var executed = false
        override fun request(): Request = requestValue
        override fun enqueue(responseCallback: Callback) { executed = true; callback = responseCallback }
        override fun execute(): Response = error("Unexpected synchronous call")
        override fun cancel() { cancelled = true; onCancel() }
        override fun isExecuted(): Boolean = executed
        override fun isCanceled(): Boolean = cancelled
        override fun clone(): Call = ManualCall(requestValue, onCancel)
        override fun timeout(): Timeout = Timeout()
        fun respond(body: ResponseBody, code: Int = 200) {
            callback.onResponse(this, Response.Builder().request(request()).protocol(Protocol.HTTP_1_1)
                .code(code).message("test").body(body).build())
        }
    }

    private class TrackingBody(
        bytes: ByteArray,
        private val mediaType: MediaType? = "text/plain; charset=UTF-8".toMediaType(),
        private val failure: IOException? = null,
        private val beforeRead: () -> Unit = {},
    ) : ResponseBody() {
        @Volatile var closed = false
        var readBytes = 0L
        private val contents = Buffer().write(bytes)
        private val bufferedSource = object : Source {
            override fun read(sink: Buffer, byteCount: Long): Long {
                beforeRead()
                failure?.let { throw it }
                return contents.read(sink, byteCount).also { if (it > 0) readBytes += it }
            }
            override fun timeout(): Timeout = Timeout()
            override fun close() { closed = true }
        }.buffer()
        override fun contentType(): MediaType? = mediaType
        override fun contentLength(): Long = -1L
        override fun source(): BufferedSource = bufferedSource
    }
}
