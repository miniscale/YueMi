package io.legado.app.ui.debug

import io.legado.app.help.http.StrResponse
import io.legado.app.help.http.UrlRecordInterceptor
import io.legado.app.help.http.text
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal const val MAX_DEBUG_RESPONSE_BYTES = 1024 * 1024
internal const val DEBUG_RESPONSE_TRUNCATED = "\n\n[响应已截断：仅预览前 1 MiB]"

// 独立创建客户端，不继承应用客户端的 Cookie／代理配置，但保留请求诊断拦截器。
// 页面通过 remember 复用此客户端及连接池；keepalive 连接复用不等于定时发送保活请求。
internal fun createDebugHttpClient(): OkHttpClient = OkHttpClient.Builder()
    .addInterceptor(UrlRecordInterceptor)
    .build()

internal data class DebugHttpPreview(
    val response: StrResponse,
    val byteCount: Long,
    val truncated: Boolean,
)

/**
 * 异步读取有界响应预览，最多保留前 1 MiB 正文；返回元数据及文本前通过 use 关闭原始响应。
 * 读取期间保持续体挂起，让协程取消仍能传递到 Call.cancel()，并在每轮读取前检查取消状态。
 * 返回值中的 raw 仅用于访问响应元数据，不能再读取已关闭的原始响应体。
 */
internal suspend fun Call.awaitDebugPreview(): DebugHttpPreview = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            try {
                val preview = response.use {
                    if (!continuation.isActive) return
                    val body = response.body
                    val buffer = Buffer()
                    val source = body.source()
                    // 多读 1 字节区分恰好达到上限与确实超限；这里只限制预览缓冲，不代表网络总流量。
                    val readLimit = MAX_DEBUG_RESPONSE_BYTES + 1L
                    while (buffer.size < readLimit) {
                        if (!continuation.isActive) return
                        if (source.read(buffer, minOf(8192L, readLimit - buffer.size)) == -1L) break
                    }
                    val truncated = buffer.size > MAX_DEBUG_RESPONSE_BYTES
                    val bytes = buffer.readByteArray(minOf(buffer.size, MAX_DEBUG_RESPONSE_BYTES.toLong()))
                    // 仅解码有界副本，沿用 text() 的 UTF-8 BOM 移除及字符集检测逻辑。
                    val text = bytes.toResponseBody(body.contentType()).text()
                    DebugHttpPreview(
                        response = StrResponse(response, text + if (truncated) DEBUG_RESPONSE_TRUNCATED else ""),
                        byteCount = bytes.size.toLong(),
                        truncated = truncated,
                    )
                }
                continuation.resume(preview)
            } catch (e: Exception) {
                continuation.resumeWithException(e)
            }
        }
    })
}
