package io.legado.app.help.glide

import android.text.TextUtils
import com.bumptech.glide.load.Options
import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.load.data.DataFetcher
import io.legado.app.utils.ImageUtils
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import okhttp3.MediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executors

/** 取消和释放可能先于 OkHttp 响应回调发生，迟到的响应也必须有关闭者。 */
class OkHttpStreamFetcherTest {
    @After fun tearDown() = unmockkAll()

    @Test fun `response arriving after cancellation is closed`() = assertLateResponseClosed { it.cancel() }

    @Test fun `response arriving after cleanup is closed`() = assertLateResponseClosed { it.cleanup() }

    @Test fun `cancellation does not wait for a successful external callback`() = assertCallbackDoesNotLockCancellation(200)

    @Test fun `cancellation does not wait for a failed external callback`() = assertCallbackDoesNotLockCancellation(500)

    private fun assertCallbackDoesNotLockCancellation(code: Int) {
        mockkStatic(TextUtils::class)
        every { TextUtils.isEmpty(any()) } answers { firstArg<CharSequence?>().isNullOrEmpty() }
        mockkObject(ImageUtils)
        every { ImageUtils.skipDecode(any(), any()) } returns true
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val callback = object : DataFetcher.DataCallback<InputStream> {
            override fun onDataReady(data: InputStream?) { entered.countDown(); release.await() }
            override fun onLoadFailed(e: Exception) { entered.countDown(); release.await() }
        }
        val fetcher = OkHttpStreamFetcher(GlideUrl("https://example.org/a.jpg"), Options())
        fetcher.javaClass.getDeclaredField("callback").apply { isAccessible = true }.set(fetcher, callback)
        val response = Response.Builder().request(Request.Builder().url("https://example.org/a.jpg").build())
            .protocol(Protocol.HTTP_1_1).code(code).message("result")
            .body(object : ResponseBody() {
                private val input = Buffer().writeUtf8("image")
                override fun contentType(): MediaType? = null
                override fun contentLength(): Long = 5
                override fun source(): BufferedSource = input
            }).build()
        val executor = Executors.newFixedThreadPool(2)
        try {
            val delivery = executor.submit {
                if (code < 400) fetcher.onResponse(mockk(), response)
                else fetcher.onFailure(mockk(), IOException("网络失败"))
            }
            assertTrue("响应必须进入外部回调", entered.await(3, TimeUnit.SECONDS))
            val cancelled = CountDownLatch(1)
            val cancellation = executor.submit { fetcher.cancel(); cancelled.countDown() }
            assertTrue("取消不能持有 Glide 锁等待外部回调", cancelled.await(1, TimeUnit.SECONDS))
            release.countDown()
            delivery.get(3, TimeUnit.SECONDS)
            cancellation.get(3, TimeUnit.SECONDS)
        } finally {
            release.countDown()
            executor.shutdownNow()
            executor.awaitTermination(3, TimeUnit.SECONDS)
            fetcher.cleanup()
        }
    }

    private fun assertLateResponseClosed(stop: (OkHttpStreamFetcher) -> Unit) {
        mockkStatic(TextUtils::class)
        every { TextUtils.isEmpty(any()) } answers { firstArg<CharSequence?>().isNullOrEmpty() }
        mockkObject(ImageUtils)
        every { ImageUtils.skipDecode(any(), any()) } returns true
        var closed = false
        val body = object : ResponseBody() {
            private val input = object : ForwardingSource(Buffer().writeUtf8("image")) {
                override fun close() {
                    closed = true
                    super.close()
                }
            }.buffer()
            override fun contentType(): MediaType? = null
            override fun contentLength(): Long = 5
            override fun source(): BufferedSource = input
        }
        val response = Response.Builder().request(Request.Builder().url("https://example.org/a.jpg").build())
            .protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body).build()
        val fetcher = OkHttpStreamFetcher(GlideUrl("https://example.org/a.jpg"), Options())
        stop(fetcher)
        try {
            fetcher.onResponse(mockk(), response)
            assertTrue("取消后交付的响应体应立即关闭", closed)
        } finally {
            fetcher.cleanup()
        }
    }
}
