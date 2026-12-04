package io.legado.app

import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.data.entities.HttpTTS
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.service.HttpReadAloudService
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.InputStream
import java.lang.reflect.InvocationTargetException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn

/** 验证真实 TTS 规则传输与服务响应判定，不覆盖播放器解码。 */
class HttpTtsTest {

    @Test
    fun postRuleEncodesSpeechTextAndPreservesAudioBytes(): Unit = runBlocking {
        // 包含零字节和非 UTF-8 字节，避免仅验证字符串往返；无需模拟可播放的音频文件。
        val audio = byteArrayOf(0x49, 0x44, 0x33, 0, -1, 0x7f, -128)
        TtsServer("200 OK", "audio/mpeg", audio).use { server ->
            analyzeUrl(server.url).getResponseAwait().use { response ->
                assertTrue(response.isSuccessful)
                assertEquals(200, response.code)
                assertEquals("audio/mpeg", response.header("Content-Type"))
                assertArrayEquals(audio, response.body.bytes())
            }
            assertSpeechRequest(server.request())
        }
    }

    @Test
    fun httpErrorStatusAndBodyRemainVisible(): Unit = runBlocking {
        val error = """{"err_no":503,"err_msg":"unavailable"}""".toByteArray()
        TtsServer("503 Service Unavailable", "application/json", error).use { server ->
            analyzeUrl(server.url).getResponseAwait().use { response ->
                assertFalse(response.isSuccessful)
                assertEquals(503, response.code)
                assertEquals("application/json", response.header("Content-Type"))
                assertArrayEquals(error, response.body.bytes())
            }
            assertSpeechRequest(server.request())
        }
    }

    @Test
    fun jsonErrorBodyWithSuccessfulStatusRemainsJson(): Unit = runBlocking {
        val error = """{"err_no":500,"err_msg":"invalid speech text"}""".toByteArray()
        TtsServer("200 OK", "application/json", error).use { server ->
            analyzeUrl(server.url).getResponseAwait().use { response ->
                // HTTP 成功并不表示返回了音频，传输层保留服务端的错误正文。
                assertTrue(response.isSuccessful)
                assertEquals(200, response.code)
                assertEquals("application/json", response.header("Content-Type"))
                assertArrayEquals(error, response.body.bytes())
            }
            assertSpeechRequest(server.request())
        }
    }

    @Test
    fun emptyAudioBodyRemainsEmptyDespiteSuccessfulStatus(): Unit = runBlocking {
        TtsServer("200 OK", "audio/mpeg", byteArrayOf()).use { server ->
            analyzeUrl(server.url).getResponseAwait().use { response ->
                assertTrue(response.isSuccessful)
                assertEquals(200, response.code)
                assertEquals("audio/mpeg", response.header("Content-Type"))
                assertEquals(0L, response.body.contentLength())
                assertArrayEquals(byteArrayOf(), response.body.bytes())
            }
            assertSpeechRequest(server.request())
        }
    }

    @Test(timeout = 15_000)
    fun serviceRejectsJsonAndHtmlErrorBodies(): Unit = runBlocking {
        for ((type, error) in listOf(
            "application/json" to """{"err_no":500,"err_msg":"invalid speech text"}""",
            "text/html; charset=utf-8" to "<html><body>TTS unavailable</body></html>",
        )) {
            TtsServer("200 OK", type, error.toByteArray()).use { server ->
                // 调用生产响应判定与首次失败返回 null 的分支，不复制 Content-Type 判定。
                assertNull(serviceSpeakStream(server.url))
                assertSpeechRequest(server.request())
            }
        }
    }

    @Test(timeout = 15_000)
    fun serviceReturnsAudioBytesFromRealResponse(): Unit = runBlocking {
        val audio = byteArrayOf(0x49, 0x44, 0x33, 0, -1)
        TtsServer("200 OK", "audio/mpeg", audio).use { server ->
            val stream = serviceSpeakStream(server.url)
            assertNotNull(stream)
            stream!!.use { assertArrayEquals(audio, it.readBytes()) }
            assertSpeechRequest(server.request())
        }
    }

    @Test(timeout = 15_000)
    fun serviceRejectsEmptyAudioResponse(): Unit = runBlocking {
        TtsServer("200 OK", "audio/mpeg", byteArrayOf()).use { server ->
            // HTTP 成功且类型为音频仍不足以接受空正文；走生产错误分支返回 null。
            assertNull(serviceSpeakStream(server.url))
            assertSpeechRequest(server.request())
        }
    }

    @Test(timeout = 15_000)
    fun stalledResponseHeadersTimeOutAndCloseConnection(): Unit = runBlocking {
        assertReadTimeout(Stall.HEADERS)
    }

    @Test(timeout = 15_000)
    fun stalledResponseBodyTimesOutAndClosesConnection(): Unit = runBlocking {
        assertReadTimeout(Stall.BODY)
    }

    private suspend fun assertReadTimeout(stall: Stall) {
        TtsServer("200 OK", "audio/mpeg", byteArrayOf(1), stall).use { server ->
            val request = analyzeUrl(server.url, readTimeout = 300)
            var receivedHeaders = false
            val started = SystemClock.elapsedRealtime()
            val failure = runCatching {
                request.getResponseAwait().use { response ->
                    receivedHeaders = true
                    response.body.bytes()
                }
            }.exceptionOrNull()
            val elapsed = SystemClock.elapsedRealtime() - started
            assertTrue("Expected socket read timeout, got $failure", failure is SocketTimeoutException)
            assertEquals(stall == Stall.BODY, receivedHeaders)
            assertTrue("Read timeout took ${elapsed}ms", elapsed in 200L..5_000L)
            server.assertClientClosed()
            assertSpeechRequest(server.request())
        }
    }

    private suspend fun serviceSpeakStream(url: String): InputStream? {
        // LifecycleService 构造需要主线程；不启动生命周期，避免创建播放器/通知/缓存。
        lateinit var service: HttpReadAloudService
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            service = HttpReadAloudService()
        }
        HttpReadAloudService::class.java.getDeclaredField("speechRate").apply {
            isAccessible = true
            setInt(service, 15)
        }
        val method = HttpReadAloudService::class.java.getDeclaredMethod(
            "getSpeakStream", HttpTTS::class.java, String::class.java, Continuation::class.java
        ).apply { isAccessible = true }
        val tts = HttpTTS(url = speechRule(url), concurrentRate = null)
        return suspendCoroutineUninterceptedOrReturn<InputStream?> { continuation ->
            try {
                method.invoke(service, tts, "魔神 A+B&?", continuation)
            } catch (error: InvocationTargetException) {
                throw error.targetException
            }
        }
    }

    private fun analyzeUrl(url: String, readTimeout: Long = 5_000): AnalyzeUrl = AnalyzeUrl(
        speechRule(url),
        speakText = "魔神 A+B&?",
        speakSpeed = 15,
        readTimeout = readTimeout,
        callTimeout = 10_000,
    )

    private fun speechRule(url: String): String = """
        $url,{
            "method": "POST",
            "body": "tex={{java.encodeURI(java.encodeURI(speakText))}}&spd={{(speakSpeed + 5) / 10 + 4}}&per=4114&cuid=baidu_speech_demo&idx=1&cod=2&lan=zh&ctp=1&pdt=220&vol=5&aue=6&pit=5&_res_tag_=audio"
        }
    """.trimIndent()

    private fun assertSpeechRequest(request: CapturedRequest) {
        assertEquals("POST /text2audio HTTP/1.1", request.requestLine)
        assertEquals("application/x-www-form-urlencoded", request.contentType.substringBefore(';'))
        val body = request.body.toString(Charsets.US_ASCII)
        assertEquals(
            "tex=%25E9%25AD%2594%25E7%25A5%259E%2BA%252BB%2526%253F" +
                "&spd=6&per=4114&cuid=baidu_speech_demo&idx=1&cod=2&lan=zh&ctp=1" +
                "&pdt=220&vol=5&aue=6&pit=5&_res_tag_=audio",
            body,
        )
        val encodedText = body.substringAfter("tex=").substringBefore('&')
        assertEquals("魔神 A+B&?", URLDecoder.decode(URLDecoder.decode(encodedText, "UTF-8"), "UTF-8"))
    }

    private data class CapturedRequest(
        val requestLine: String,
        val contentType: String,
        val body: ByteArray,
    )

    private enum class Stall { NONE, HEADERS, BODY }

    private class TtsServer(
        status: String,
        contentType: String,
        bytes: ByteArray,
        stall: Stall = Stall.NONE,
    ) : AutoCloseable {
        private val listener = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).apply {
            soTimeout = 5_000
        }
        private val activeSocket = AtomicReference<Socket?>()
        private val clientClosed = CountDownLatch(1)
        val url = "http://127.0.0.1:${listener.localPort}/text2audio"
        private val exchange = FutureTask<CapturedRequest> {
            listener.accept().use { socket ->
                activeSocket.set(socket)
                check(!listener.isClosed) { "Server closed while accepting request" }
                socket.soTimeout = 5_000
                // 直接从同一个字节流读取头与正文，避免字符缓冲器预读吞掉 POST 正文。
                val input = socket.getInputStream()
                val header = StringBuilder()
                while (!header.endsWith("\r\n\r\n")) {
                    val next = input.read()
                    check(next >= 0) { "Client closed before sending request headers" }
                    header.append(next.toChar())
                    check(header.length <= 16_384) { "Request headers exceed test limit" }
                }
                val lines = header.toString().split("\r\n")
                val headers = lines.drop(1).filter { it.contains(':') }.associate {
                    it.substringBefore(':').lowercase() to it.substringAfter(':').trim()
                }
                val length = headers.getValue("content-length").toInt()
                check(length in 0..16_384) { "Request body exceeds test limit" }
                val body = ByteArray(length)
                var offset = 0
                while (offset < length) {
                    val count = input.read(body, offset, length - offset)
                    check(count > 0) { "Client closed before sending request body" }
                    offset += count
                }
                if (stall != Stall.HEADERS) {
                    val output = socket.getOutputStream()
                    val responseLength = if (stall == Stall.BODY) bytes.size + 1024 else bytes.size
                    output.write(
                        ("HTTP/1.1 $status\r\nContent-Type: $contentType\r\n" +
                            "Content-Length: $responseLength\r\nConnection: close\r\n\r\n")
                            .toByteArray(Charsets.US_ASCII)
                    )
                    output.write(bytes)
                    output.flush()
                }
                if (stall != Stall.NONE) {
                    // 由客户端超时关闭连接，服务器不主动制造 EOF 或截断响应。
                    while (input.read() != -1) { }
                    clientClosed.countDown()
                }
                CapturedRequest(lines.first(), headers.getValue("content-type"), body)
            }
        }
        private val worker = thread(isDaemon = true, name = "tts-test-http") { exchange.run() }

        fun request(): CapturedRequest = exchange.get(5, TimeUnit.SECONDS)

        fun assertClientClosed() {
            assertTrue("Timed-out client did not close its socket", clientClosed.await(1, TimeUnit.SECONDS))
        }

        override fun close() {
            listener.close()
            activeSocket.get()?.close()
            worker.join(2_000)
            assertFalse("TTS loopback server worker did not terminate", worker.isAlive)
        }
    }
}
