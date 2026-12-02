package io.legado.app.data.repository

import android.os.SystemClock
import android.util.Log
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.domain.model.ReviewCardPlacement
import io.legado.app.domain.model.ReviewCardRequest
import io.legado.app.domain.model.ReviewCardRules
import io.legado.app.domain.model.ReviewCardTypeRule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** Real Factory transport: neither the socket nor Repository's fetch is mocked. */
class CardReviewTransportAndroidTest {
    private val servers = mutableListOf<CardServer>()

    @After
    fun tearDown() {
        // Close every server even if joining an earlier worker fails.
        var failure: Throwable? = null
        servers.forEach { server ->
            try {
                server.close()
            } catch (error: Throwable) {
                if (failure == null) failure = error else failure?.addSuppressed(error)
            }
        }
        servers.clear()
        failure?.let { throw it }
    }

    @Test
    fun delayedHeadersFallBackWithoutParsingAndCloseTheSocket(): Unit = runBlocking {
        assertRequestDeadline(Stall.HEADERS)
    }

    @Test
    fun successfulHeadersWithStalledBodyFallBackWithoutParsingAndCloseTheSocket(): Unit = runBlocking {
        assertRequestDeadline(Stall.BODY)
    }

    @Test
    fun outerCancellationWhileWaitingForHeadersPropagatesAndClosesTheSocket(): Unit = runBlocking {
        assertOuterCancellation(Stall.HEADERS)
    }

    @Test
    fun outerCancellationWhileReadingBodyPropagatesAndClosesTheSocket(): Unit = runBlocking {
        assertOuterCancellation(Stall.BODY)
    }

    private suspend fun assertRequestDeadline(stall: Stall) {
        val fixture = fixture(stall)
        // Initialize the real client/AnalyzeUrl on a successful request outside the measured budget.
        fixture.warmUp()
        val started = SystemClock.elapsedRealtime()
        val result = withContext(Dispatchers.IO) { fixture.repository.load(fixture.request) }
        val elapsed = SystemClock.elapsedRealtime() - started

        assertEquals(fixture.request.identity, result.identity)
        assertEquals(fixture.request.existing, result.cards)
        assertEquals(0, fixture.parseCalls.get())
        val diagnostic = result.diagnostics.single { it.kind == "godReview" }
        assertEquals("fallback", diagnostic.status)
        assertEquals(1, diagnostic.count)
        assertTrue("Unexpected failure reason: ${diagnostic.reason}",
            diagnostic.reason in setOf("request_failed", "request_timeout"))
        assertEquals("body", result.diagnostics.single { it.kind == "chapterSay" }.status)
        assertTrue("1200ms $stall request took ${elapsed}ms", elapsed in 800L..3_500L)
        fixture.server.assertClientClosed()
        Log.i(TAG, "deadline phase=$stall elapsedMs=$elapsed reason=${diagnostic.reason} eof=true parseCalls=0")
    }

    private suspend fun assertOuterCancellation(stall: Stall) {
        val fixture = fixture(stall)
        fixture.warmUp()
        val started = SystemClock.elapsedRealtime()
        var cancellation: CancellationException? = null
        try {
            withTimeout(150) {
                withContext(Dispatchers.IO) { fixture.repository.load(fixture.request) }
            }
        } catch (cancelled: CancellationException) {
            cancellation = cancelled
        }
        val elapsed = SystemClock.elapsedRealtime() - started
        assertTrue("Outer timeout must propagate instead of becoming fallback: $cancellation",
            cancellation is TimeoutCancellationException)
        assertEquals(0, fixture.parseCalls.get())
        assertTrue("150ms outer cancellation of $stall took ${elapsed}ms", elapsed < 1_000L)
        fixture.server.assertClientClosed()
        Log.i(TAG, "cancel phase=$stall elapsedMs=$elapsed eof=true parseCalls=0")
    }

    private fun fixture(stall: Stall): Fixture {
        val server = CardServer(stall).also { servers += it }
        // These are detached entities only: do not use create(), source fingerprints or DAO writes.
        val source = BookSource(
            bookSourceUrl = "https://card-transport-${UUID.randomUUID()}.invalid",
            bookSourceName = "Card transport test",
            enabledCookieJar = false,
            concurrentRate = null,
        )
        val book = Book(bookUrl = "${server.baseUrl}/book", origin = source.bookSourceUrl)
        val chapter = BookChapter(url = "${server.baseUrl}/chapter", bookUrl = book.bookUrl,
            baseUrl = server.baseUrl, title = "Transport test")
        val parseCalls = AtomicInteger()
        val repository = RuleReviewCardRepository(
            fetch = { url -> CardReviewGatewayFactory.fetchResponse(url, server.baseUrl,
                source, book, chapter, requestTimeoutMillis = 1_200) },
            parse = { _, _, _, _ -> parseCalls.incrementAndGet(); emptyList() },
            requestTimeoutMillis = 1_200,
        )
        val request = ReviewCardRequest(
            identity = "transport-${UUID.randomUUID()}",
            body = "captured chapter body must not replace a failed optional response",
            baseUrl = server.baseUrl,
            paragraphCount = 1,
            rules = ReviewCardRules(
                chapterUrl = "${server.baseUrl}/cards",
                types = mapOf("godReview" to ReviewCardTypeRule(provider = "rule",
                    listRule = "rows", payloadRule = "payload", paragraphIndexRule = "index")),
            ),
            existing = listOf(ReviewCardPlacement("godReview", "existing-god-card", 1),
                ReviewCardPlacement("chapterSay", "existing-chapter-card", null)),
            visibleKinds = setOf("godReview", "chapterSay"),
        )
        return Fixture(server, source, book, chapter, repository, request, parseCalls)
    }

    private data class Fixture(
        val server: CardServer,
        val source: BookSource,
        val book: Book,
        val chapter: BookChapter,
        val repository: RuleReviewCardRepository,
        val request: ReviewCardRequest,
        val parseCalls: AtomicInteger,
    ) {
        suspend fun warmUp() {
            val response = withContext(Dispatchers.IO) {
                CardReviewGatewayFactory.fetchResponse("${server.baseUrl}/ready", server.baseUrl,
                    source, book, chapter, requestTimeoutMillis = 1_200)
            }
            assertEquals("ready", response.body)
        }
    }

    private enum class Stall { HEADERS, BODY }

    /** Only peer EOF counts as cleanup; tearDown closes sockets after the assertions, never before. */
    private class CardServer(private val stall: Stall) : AutoCloseable {
        private val listener = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        private val sockets = CopyOnWriteArrayList<Socket>()
        private val closing = AtomicBoolean()
        private val failure = AtomicReference<Throwable?>()
        private val reachedStall = CountDownLatch(1)
        private val peerEof = CountDownLatch(1)
        val baseUrl = "http://127.0.0.1:${listener.localPort}"
        private val worker = thread(isDaemon = true, name = "card-transport-test-http") {
            try {
                while (!closing.get()) {
                    val socket = listener.accept()
                    sockets += socket
                    socket.use {
                        // A leaked call fails boundedly, without the server fabricating EOF.
                        socket.soTimeout = 6_000
                        val input = socket.getInputStream()
                        val header = StringBuilder()
                        while (!header.endsWith("\r\n\r\n")) {
                            val next = input.read()
                            check(next >= 0) { "Client closed before sending request headers" }
                            header.append(next.toChar())
                            check(header.length <= 16_384) { "Request header exceeds test limit" }
                        }
                        val output = socket.getOutputStream()
                        if (header.startsWith("GET /ready ")) {
                            output.write(("HTTP/1.1 200 OK\r\nContent-Type: text/plain; charset=utf-8\r\n" +
                                "Content-Length: 5\r\nConnection: close\r\n\r\nready").toByteArray(Charsets.US_ASCII))
                            output.flush()
                        } else {
                            check(header.startsWith("GET /cards ")) { "Unexpected test request" }
                            if (stall == Stall.BODY) {
                                output.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n" +
                                    "Content-Length: 1024\r\nConnection: close\r\n\r\n{").toByteArray(Charsets.US_ASCII))
                                output.flush()
                            }
                            reachedStall.countDown()
                            while (input.read() != -1) { /* Wait for the client, not a teardown close. */ }
                            peerEof.countDown()
                        }
                    }
                    sockets.remove(socket)
                }
            } catch (error: Throwable) {
                if (!closing.get()) failure.set(error)
            } finally {
                sockets.forEach { runCatching { it.close() } }
            }
        }

        fun assertClientClosed() {
            assertTrue("Request did not reach the intended $stall phase; server failure=${failure.get()}",
                reachedStall.await(1, TimeUnit.SECONDS))
            assertTrue("Client did not send EOF before teardown; server failure=${failure.get()}",
                peerEof.await(1, TimeUnit.SECONDS))
            failure.get()?.let { throw AssertionError("Loopback server failed", it) }
        }

        override fun close() {
            closing.set(true)
            try {
                listener.close()
            } finally {
                sockets.forEach { runCatching { it.close() } }
                worker.join(2_000)
            }
            assertFalse("Loopback server worker did not terminate", worker.isAlive)
        }
    }

    companion object {
        private const val TAG = "AppTag.CardReviewTransportTest"
    }
}
