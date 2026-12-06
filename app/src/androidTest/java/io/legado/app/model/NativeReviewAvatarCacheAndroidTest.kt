package io.legado.app.model

import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class NativeReviewAvatarCacheAndroidTest {
    @Before
    fun setUp() = NativeReviewAvatarCache.clear()

    @After
    fun tearDown() = NativeReviewAvatarCache.clear()

    @Test
    fun literalAvatarDownloadsOnceAndIsSharedAcrossCards(): Unit = runBlocking {
        AvatarServer(png(768, 384)).use { server ->
            val started = SystemClock.elapsedRealtime()
            val bitmaps = coroutineScope { List(3) { async { NativeReviewAvatarCache.load(server.url) } }.awaitAll() }
            val coldMs = SystemClock.elapsedRealtime() - started
            val first = assertNotNullBitmap(bitmaps.first())
            assertTrue(first.width <= 192 && first.height <= 192)
            bitmaps.forEach { assertSame(first, it) }
            val warmStart = SystemClock.elapsedRealtime()
            assertSame(first, NativeReviewAvatarCache.load(server.url))
            val warmMs = SystemClock.elapsedRealtime() - warmStart
            assertEquals(1, server.requests.get())
            assertEquals(first.allocationByteCount.toLong(), NativeReviewAvatarCache.retainedBytes())
            Log.i("AppTag.NativeReviewAvatarCacheTest", "coldMs=$coldMs warmMs=$warmMs requests=${server.requests.get()} pixels=${first.width}x${first.height}")
        }
    }

    @Test
    fun sourceRuleOptionsAndExpressionsNeverReachTheNetwork() = runBlocking {
        AvatarServer(png()).use { server ->
            val options = server.url + ",{\"js\":\"cache.putMemory('native-avatar-probe','1'); result\"}"
            assertNull(NativeReviewAvatarCache.load(options))
            assertNull(NativeReviewAvatarCache.load(server.url + "/{{java.getString('secret')}}"))
            assertEquals(0, server.requests.get())
        }
    }

    @Test
    fun slowAvatarIsBoundedAndCancellationClosesTheCall() = runBlocking {
        AvatarServer(png(), stall = true).use { server ->
            val start = SystemClock.elapsedRealtime()
            assertTrue(NativeReviewAvatarCache.loadAll(listOf(server.url)).isEmpty())
            val elapsed = SystemClock.elapsedRealtime() - start
            assertTrue("Avatar timeout took ${elapsed}ms", elapsed < 1_800)
            assertTrue("Timed-out call must close its socket", server.closed.await(1, TimeUnit.SECONDS))
            Log.i("AppTag.NativeReviewAvatarCacheTest", "slowAvatarMs=$elapsed closed=true")
        }
        AvatarServer(png(), stall = true).use { server ->
            val start = SystemClock.elapsedRealtime()
            assertNull(withTimeoutOrNull(150) { NativeReviewAvatarCache.load(server.url) })
            assertTrue("Cancelled call must close its socket", server.closed.await(1, TimeUnit.SECONDS))
            assertTrue(SystemClock.elapsedRealtime() - start < 1_200)
        }
    }

    @Test
    fun oversizedAndBrokenImagesAreNegativeCached() = runBlocking {
        for (bytes in listOf(ByteArray(2 * 1024 * 1024 + 1), byteArrayOf(1, 2, 3))) {
            NativeReviewAvatarCache.clear()
            AvatarServer(bytes).use { server ->
                assertNull(NativeReviewAvatarCache.load(server.url))
                assertNull(NativeReviewAvatarCache.load(server.url))
                assertEquals(1, server.requests.get())
                assertEquals(0L, NativeReviewAvatarCache.retainedBytes())
            }
        }
    }

    @Test
    fun manyDistinctCardsShareOnePixelBudgetWithoutRecyclingLiveReferences(): Unit = runBlocking {
        AvatarServer(png(192, 192)).use { server ->
            val first = assertNotNullBitmap(NativeReviewAvatarCache.load(server.url + "?id=first"))
            repeat(40) { index ->
                assertNotNull(NativeReviewAvatarCache.load(server.url + "?id=$index"))
                assertTrue(NativeReviewAvatarCache.retainedBytes() <= NativeReviewAvatarCache.MAX_CACHE_BYTES)
            }
            assertFalse("Eviction must not recycle an avatar being drawn", first.isRecycled)
            assertEquals(Color.GREEN, first.getPixel(0, 0))
            assertTrue(NativeReviewAvatarCache.retainedBytes() > 3 * 1024 * 1024)
            Log.i("AppTag.NativeReviewAvatarCacheTest", "distinctAvatars=41 retainedBytes=${NativeReviewAvatarCache.retainedBytes()} budget=${NativeReviewAvatarCache.MAX_CACHE_BYTES}")
        }
    }

    @Test
    fun exhaustedChapterBudgetKeepsWarmHitsWithoutStartingColdRequests() = runBlocking {
        AvatarServer(png()).use { server ->
            val warm = assertNotNullBitmap(NativeReviewAvatarCache.load(server.url))
            var now = 0L
            val budget = NativeReviewAvatarBudget { now }
            budget.await { now = 1_200L }
            val cold = server.url + "?cold=true"
            val result = NativeReviewAvatarCache.loadAll(listOf(cold, server.url), budget)
            assertEquals(setOf(server.url), result.keys)
            assertSame(warm, result[server.url])
            assertEquals(1, server.requests.get())
        }
    }

    private fun assertNotNullBitmap(value: Bitmap?): Bitmap {
        assertNotNull(value)
        return value!!
    }

    private fun png(width: Int = 4, height: Int = 4): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }
        return try {
            ByteArrayOutputStream().use { output ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
                output.toByteArray()
            }
        } finally { bitmap.recycle() }
    }

    private class AvatarServer(private val bytes: ByteArray, private val stall: Boolean = false) : AutoCloseable {
        private val server = ServerSocket(0)
        private val sockets = mutableListOf<Socket>()
        val url = "http://127.0.0.1:${server.localPort}/avatar.png"
        val requests = AtomicInteger()
        val closed = CountDownLatch(1)
        private val worker = thread(isDaemon = true, name = "avatar-test-http") {
            try {
                while (!server.isClosed) {
                    val socket = server.accept()
                    synchronized(sockets) { sockets.add(socket) }
                    socket.use {
                        val reader = socket.getInputStream().bufferedReader()
                        while (!reader.readLine().isNullOrEmpty()) { /* 读完 HTTP 请求头。 */ }
                        requests.incrementAndGet()
                        if (stall) {
                            while (socket.getInputStream().read() != -1) { /* 等待客户端取消。 */ }
                            closed.countDown()
                        } else {
                            val output = socket.getOutputStream()
                            output.write("HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                            output.write(bytes)
                            output.flush()
                        }
                    }
                }
            } catch (_: java.io.IOException) { /* 清理时关闭监听及已接入的 socket，以中断 accept/read/write。 */ }
        }

        override fun close() {
            server.close()
            synchronized(sockets) { sockets.forEach { runCatching { it.close() } } }
            worker.join(1_000)
        }
    }
}
