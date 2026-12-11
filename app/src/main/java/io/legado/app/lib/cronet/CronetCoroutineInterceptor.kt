package io.legado.app.lib.cronet

import androidx.annotation.Keep
import io.legado.app.utils.printOnDebug
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import okhttp3.internal.http.receiveHeaders
import org.chromium.net.UrlRequest
import org.chromium.net.UrlResponseInfo
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@Keep
@Suppress("unused")
class CronetCoroutineInterceptor(private val cookieJar: CookieJar) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        if (chain.call().isCanceled()) {
            throw IOException("Canceled")
        }
        val original: Request = chain.request()
        // Cronet 未能安装或引擎尚未就绪时，沿用 OkHttp 请求链。
        return if (!CronetLoader.install() || cronetEngine == null) {
            chain.proceed(original)
        } else try {
            val builder: Request.Builder = original.newBuilder()
            // 移除可能触发 400 的 Keep-Alive，并交由 Cronet 管理压缩协商。
            builder.removeHeader("Keep-Alive")
            builder.removeHeader("Accept-Encoding")
            val newReq = builder.build().let {
                if (io.legado.app.help.http.CookieManager.isEnabled(it)) {
                    io.legado.app.help.http.CookieManager.loadRequest(it)
                } else it
            }
            val timeout = chain.call().timeout().timeoutNanos() / 1000000
            runBlocking() {
                if (timeout > 0) {
                    withTimeout(timeout) {
                        proceedWithCronet(newReq, chain.call(), chain.readTimeoutMillis()).also { response ->
                            cookieJar.receiveHeaders(newReq.url, response.headers)
                        }
                    }
                } else {
                    proceedWithCronet(newReq, chain.call(), chain.readTimeoutMillis()).also { response ->
                        cookieJar.receiveHeaders(newReq.url, response.headers)
                    }
                }
            }

        } catch (e: Exception) {
            if (!CronetFallbackPolicy.canReplay(original.method, original.body != null, chain.call().isCanceled())) {
                throw IOException("Cronet request failed; request was not replayed", e)
            }
            // 仅安全读取允许跨引擎回退。
            if (!e.message.toString().contains("ERR_CERT_", true)
                && !e.message.toString().contains("ERR_SSL_", true)
            ) {
                e.printOnDebug()
            }
            chain.proceed(original)
        }

    }


    private suspend fun proceedWithCronet(
        request: Request,
        call: Call,
        readTimeoutMillis: Int
    ): Response =
        suspendCancellableCoroutine<Response> { coroutine ->

            val callBack = object : AbsCallBack(request, call, readTimeoutMillis) {
                override fun waitForDone(urlRequest: UrlRequest): Response {
                    TODO("Not yet implemented")
                }

                override fun onError(error: IOException) {
                    coroutine.resumeWithException(error)
                }

                override fun onSuccess(response: Response) {
                    coroutine.resume(response)
                }

                override fun onCanceled(request: UrlRequest?, info: UrlResponseInfo?) {
                    super.onCanceled(request, info)
                    coroutine.cancel()
                }


            }

            val req = buildRequest(request, callBack)?.also { it.start() }
            coroutine.invokeOnCancellation {
                req?.cancel()
            }


        }


    /** 将 CookieJar 为该地址选出的 Cookie 拼为请求头值，如 `a=b; c=d`，不包含响应属性。 */
    private fun getCookie(url: HttpUrl): String = buildString {
        val cookies = cookieJar.loadForRequest(url)
        cookies.forEachIndexed { index, cookie ->
            if (index > 0) append("; ")
            append(cookie.name).append('=').append(cookie.value)
        }
    }
}