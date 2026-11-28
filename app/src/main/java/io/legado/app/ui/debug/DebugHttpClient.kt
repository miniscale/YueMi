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

// Keep tool traffic isolated from the app client's cookies/proxy, but include diagnostics.
internal fun createDebugHttpClient(): OkHttpClient = OkHttpClient.Builder()
    .addInterceptor(UrlRecordInterceptor)
    .build()

internal data class DebugHttpPreview(
    val response: StrResponse,
    val byteCount: Long,
    val truncated: Boolean,
)

/**
 * Await a bounded preview, closing the live response before returning metadata and text.
 * Keep the continuation suspended during reading so cancellation still cancels the call.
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
                    // One extra byte distinguishes exact-limit bodies from truncated previews.
                    val readLimit = MAX_DEBUG_RESPONSE_BYTES + 1L
                    while (buffer.size < readLimit) {
                        if (!continuation.isActive) return
                        if (source.read(buffer, minOf(8192L, readLimit - buffer.size)) == -1L) break
                    }
                    val truncated = buffer.size > MAX_DEBUG_RESPONSE_BYTES
                    val bytes = buffer.readByteArray(minOf(buffer.size, MAX_DEBUG_RESPONSE_BYTES.toLong()))
                    // Decode only the bounded copy using the existing charset/BOM detection path.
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
