package io.legado.app.help.http

import io.legado.app.data.appDb
import io.legado.app.data.entities.UrlRecord
import io.legado.app.data.repository.debug.DebugEventCenter
import io.legado.app.help.config.AppConfig
import io.legado.app.model.debug.DebugCategory
import io.legado.app.model.debug.DebugEvent
import io.legado.app.model.debug.DebugLevel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Response
import okio.Buffer
import okio.ForwardingSink
import okio.buffer
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * URL访问记录拦截器。
 *
 * 数据库记录和调试采集由两个独立开关控制：关闭两者时保持请求链的零额外工作；
 * 只开启调试采集时不会触碰 Room。请求体只读取已知长度、可重复且不超过 1000 字节的 POST。
 */
object UrlRecordInterceptor : Interceptor {

    private const val MAX_REQUEST_BODY_BYTES = 1000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Throws(IOException::class)
    override fun intercept(chain: Interceptor.Chain): Response {
        // Sample before the flag so clearing/disabling cannot revive an in-flight request.
        val responseGeneration = DebugResponseStore.generationTicket()
        val shouldRecordUrl = AppConfig.recordUrl
        val shouldCollectDebugLog = AppConfig.debugLogFloatingBall
        if (!shouldRecordUrl && !shouldCollectDebugLog) {
            return chain.proceed(chain.request())
        }

        val request = chain.request()
        val eventId = if (shouldCollectDebugLog) UUID.randomUUID().toString() else null
        val startTime = System.currentTimeMillis()
        val startNanos = System.nanoTime()
        var responseCode = 0
        var failure: Throwable? = null

        try {
            val response = chain.proceed(request)
            responseCode = response.code
            if (eventId == null) return response
            return runCatching {
                val body = response.body
                val capturedBody = DebugResponseStore.capture(eventId, body, responseGeneration)
                if (capturedBody === body) response else response.newBuilder().body(capturedBody).build()
            }.getOrDefault(response)
        } catch (t: Throwable) {
            failure = t
            throw t
        } finally {
            val duration = elapsedMillis(startNanos)
            // Logging is best effort and must never replace the response or network exception.
            try {
                val requestBody = captureRequestBody(request)
                val errorMessage = failure?.message ?: failure?.javaClass?.simpleName
                val record = if (shouldRecordUrl) {
                    runCatching {
                        UrlRecord(
                            url = request.url.toString(),
                            domain = request.url.host,
                            method = request.method,
                            sourceName = request.header("X-Source-Name"),
                            sourceUrl = request.header("X-Source-Url"),
                            timestamp = startTime,
                            responseCode = responseCode,
                            duration = duration,
                            requestBody = requestBody,
                            errorMsg = errorMessage
                        )
                    }.getOrNull()
                } else {
                    null
                }
                val event = if (eventId != null) {
                    runCatching {
                        createDebugEvent(
                            id = eventId,
                            request = request,
                            responseCode = responseCode,
                            duration = duration,
                            requestBody = requestBody,
                            failure = failure,
                            errorMessage = errorMessage
                        )
                    }.getOrNull()
                } else {
                    null
                }
                enqueueLog {
                    event?.let {
                        runCatching { DebugEventCenter.emit(it, responseGeneration = responseGeneration) }
                    }
                    record?.let {
                        runCatching { appDb.urlRecordDao.insert(it) }
                    }
                }
            } catch (_: Throwable) {
                // Diagnostics must not change the request outcome.
            }
        }
    }

    private fun createDebugEvent(
        id: String,
        request: okhttp3.Request,
        responseCode: Int,
        duration: Long,
        requestBody: String?,
        failure: Throwable?,
        errorMessage: String?
    ): DebugEvent {
        val url = request.url
        val domain = url.host
        val sourceName = request.header("X-Source-Name")
        val sourceUrl = request.header("X-Source-Url")
        val sanitizedUrl = sanitizeUrl(url)
        val level = when {
            failure != null -> DebugLevel.ERROR
            responseCode in 400..499 -> DebugLevel.WARN
            responseCode in 500..599 -> DebugLevel.ERROR
            else -> DebugLevel.INFO
        }
        return DebugEvent(
            id = id,
            level = level,
            category = DebugCategory.NETWORK,
            message = "${request.method} $sanitizedUrl $responseCode ${duration}ms",
            detail = buildString {
                appendLine("Domain: $domain")
                sourceName?.let { appendLine("Source: $it") }
                sourceUrl?.let { appendLine("SourceURL: $it") }
                requestBody?.let { appendLine("RequestBody: $it") }
                errorMessage?.let { appendLine("Error: $it") }
            },
            url = sanitizedUrl,
            method = request.method,
            statusCode = if (responseCode > 0) responseCode else null,
            duration = duration,
            requestHeaders = request.headers.toMap(),
            userAgent = request.header("User-Agent"),
            cookies = request.header("Cookie"),
            sourceName = sourceName,
            sourceUrl = sourceUrl,
            throwable = failure,
            tags = mapOf(
                "domain" to domain,
                "responseCode" to responseCode.toString()
            )
        )
    }

    private fun captureRequestBody(request: okhttp3.Request): String? {
        if (!request.method.equals("POST", ignoreCase = true)) return null
        val body = request.body ?: return null
        return try {
            if (body.isOneShot() || body.isDuplex()) return null
            val length = body.contentLength()
            if (length < 0L || length > MAX_REQUEST_BODY_BYTES) return null
            val buffer = Buffer()
            val limitedSink = object : ForwardingSink(buffer) {
                private var written = 0L

                override fun write(source: Buffer, byteCount: Long) {
                    if (byteCount > MAX_REQUEST_BODY_BYTES - written) {
                        throw IOException("Request body exceeds preview limit")
                    }
                    super.write(source, byteCount)
                    written += byteCount
                }
            }.buffer()
            body.writeTo(limitedSink)
            limitedSink.flush()
            buffer.readUtf8()
        } catch (_: Throwable) {
            null
        }
    }

    private fun enqueueLog(block: suspend () -> Unit) {
        try {
            scope.launch {
                try {
                    block()
                } catch (_: Throwable) {
                    // Logging is intentionally isolated from the request call.
                }
            }
        } catch (_: Throwable) {
            // A cancelled diagnostic scope is not a request failure.
        }
    }

    private fun elapsedMillis(startNanos: Long): Long {
        val elapsedNanos = System.nanoTime() - startNanos
        return if (elapsedNanos <= 0L) 0L else TimeUnit.NANOSECONDS.toMillis(elapsedNanos)
    }

    /** 调试 URL 脱敏，移除用户信息并保留非敏感查询参数的原始编码。 */
    private fun sanitizeUrl(url: HttpUrl): String {
        if (url.encodedQuery == null) {
            return url.newBuilder().username("").password("").build().toString()
        }

        return try {
            val query = url.encodedQuery!!
            val sanitizedQuery = StringBuilder(query.length)
            var parameterStart = 0
            var parameterIndex = 0
            while (parameterStart <= query.length) {
                val parameterEnd = query.indexOf('&', parameterStart).let {
                    if (it == -1) query.length else it
                }
                if (parameterIndex > 0) sanitizedQuery.append('&')
                var equalsIndex = parameterStart
                while (equalsIndex < parameterEnd && query[equalsIndex] != '=') equalsIndex++
                sanitizedQuery.append(query, parameterStart, equalsIndex)
                val decodedName = url.queryParameterName(parameterIndex)
                if (SENSITIVE_QUERY_PARAMETERS.any {
                        decodedName.equals(it, ignoreCase = true)
                    }
                ) {
                    sanitizedQuery.append("=***")
                } else if (equalsIndex < parameterEnd) {
                    sanitizedQuery.append(query, equalsIndex, parameterEnd)
                }
                parameterIndex++
                if (parameterEnd == query.length) break
                parameterStart = parameterEnd + 1
            }
            url.newBuilder()
                .username("")
                .password("")
                .encodedQuery(sanitizedQuery.toString())
                .build()
                .toString()
        } catch (_: Exception) {
            url.newBuilder().username("").password("").encodedQuery(null).build().toString()
        }
    }

    private val SENSITIVE_QUERY_PARAMETERS = setOf(
        "token", "access_token", "auth_token",
        "api_key", "apikey", "key",
        "password", "passwd", "pwd",
        "secret", "authorization"
    )

    /** 取消当前批次的写入，但保留 scope 供后续请求继续记录。 */
    fun cancelAll() {
        scope.coroutineContext.cancelChildren()
    }
}
