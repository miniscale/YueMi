package io.legado.app.lib.cronet

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.BuildConfig
import org.chromium.net.CronetException
import org.chromium.net.UrlRequest
import org.chromium.net.UrlResponseInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** 原生库须预先放入 CronetLoader 的私有目录；直接请求引擎，避免回退掩盖 JNI 回归。 */
@RunWith(AndroidJUnit4::class)
class CronetUpgradeAndroidTest {

    @Test(timeout = 45_000)
    fun nativeEngineLoadsExpectedVersionAndRequestsLoopbackHttp() {
        assertTrue("请先准备与 cronet.json 校验值匹配的原生库", CronetLoader.install())
        val engine = cronetEngine
        assertNotNull("真实 Cronet 引擎初始化失败", engine)
        requireNotNull(engine)
        assertTrue(
            "实际版本 ${engine.versionString} 不包含 ${BuildConfig.Cronet_Version}",
            engine.versionString.contains(BuildConfig.Cronet_Version)
        )

        val expectedBody = "cronet-native-smoke-ok"
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val executor = Executors.newFixedThreadPool(2)
        val acceptedSocket = AtomicReference<Socket?>()
        val completed = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>()
        val status = AtomicInteger()
        val responseBody = ByteArrayOutputStream()
        var request: UrlRequest? = null
        try {
            server.soTimeout = 15_000
            val served = executor.submit {
                server.accept().use { socket ->
                    acceptedSocket.set(socket)
                    socket.soTimeout = 5_000
                    val input = socket.getInputStream()
                    val headers = StringBuilder()
                    while (!headers.endsWith("\r\n\r\n")) {
                        val next = input.read()
                        check(next >= 0) { "客户端未发送完整 HTTP 请求头" }
                        headers.append(next.toChar())
                        check(headers.length <= 16_384) { "HTTP 请求头超过测试上限" }
                    }
                    check(headers.startsWith("GET /cronet-upgrade-smoke HTTP/1.1\r\n")) {
                        "收到非预期的本机请求：$headers"
                    }
                    val body = expectedBody.toByteArray(Charsets.UTF_8)
                    val output = socket.getOutputStream()
                    output.write(
                        ("HTTP/1.1 200 OK\r\n" +
                            "Content-Type: text/plain; charset=utf-8\r\n" +
                            "Content-Length: ${body.size}\r\n" +
                            "Connection: close\r\n\r\n").toByteArray(Charsets.US_ASCII)
                    )
                    output.write(body)
                    output.flush()
                }
            }
            val callback = object : UrlRequest.Callback() {
                override fun onRedirectReceived(
                    request: UrlRequest,
                    info: UrlResponseInfo,
                    newLocationUrl: String
                ) {
                    failure.set(AssertionError("本机请求不应重定向到 $newLocationUrl"))
                    request.cancel()
                    completed.countDown()
                }

                override fun onResponseStarted(request: UrlRequest, info: UrlResponseInfo) {
                    status.set(info.httpStatusCode)
                    request.read(ByteBuffer.allocateDirect(1_024))
                }

                override fun onReadCompleted(
                    request: UrlRequest,
                    info: UrlResponseInfo,
                    byteBuffer: ByteBuffer
                ) {
                    byteBuffer.flip()
                    val bytes = ByteArray(byteBuffer.remaining())
                    byteBuffer.get(bytes)
                    responseBody.write(bytes)
                    byteBuffer.clear()
                    request.read(byteBuffer)
                }

                override fun onSucceeded(request: UrlRequest, info: UrlResponseInfo) {
                    completed.countDown()
                }

                override fun onFailed(
                    request: UrlRequest,
                    info: UrlResponseInfo?,
                    error: CronetException
                ) {
                    failure.set(error)
                    completed.countDown()
                }

                override fun onCanceled(request: UrlRequest, info: UrlResponseInfo?) {
                    failure.compareAndSet(null, AssertionError("Cronet 请求被取消"))
                    completed.countDown()
                }
            }
            // 不经过项目拦截器或 OkHttp，只有原生请求成功才能满足下面的断言。
            request = engine.newUrlRequestBuilder(
                "http://127.0.0.1:${server.localPort}/cronet-upgrade-smoke",
                callback,
                executor
            ).disableCache().build()
            request.start()
            assertTrue("Cronet 请求在 15 秒内未结束", completed.await(15, TimeUnit.SECONDS))
            failure.get()?.let { throw AssertionError("真实 Cronet 请求失败", it) }
            served.get(5, TimeUnit.SECONDS)
            assertEquals(200, status.get())
            assertEquals(expectedBody, responseBody.toString(Charsets.UTF_8.name()))
        } finally {
            try {
                request?.cancel()
            } finally {
                try {
                    server.close()
                } finally {
                    try {
                        acceptedSocket.get()?.close()
                    } finally {
                        executor.shutdownNow()
                        assertTrue("测试线程未退出", executor.awaitTermination(6, TimeUnit.SECONDS))
                    }
                }
            }
        }
    }
}
