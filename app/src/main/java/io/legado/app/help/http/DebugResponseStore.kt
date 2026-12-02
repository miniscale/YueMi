package io.legado.app.help.http

import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset

/**
 * 调试响应的有界内存前缀缓存，只在业务读取正文时被动复制，不发起预读。
 *
 * 最多保留最近注册的 16 个文本响应，每个至多 64 KiB。正文不进入事件模型，
 * 只有用户请求快照时才解码。包装流仅持有轻量 token，淘汰或清空后不能恢复缓存。
 */
object DebugResponseStore {
    private const val MAX_RESPONSES = 16
    private const val MAX_RESPONSE_BYTES = 64 * 1024
    private val entries = LinkedHashMap<String, Entry>()
    @Volatile
    private var generation = 0L

    /** 请求开始、读取调试开关前取得；无锁读取，不保留响应。 */
    internal fun generationTicket(): Long = generation

    /** complete 表示读到 EOF 或已读取声明长度；truncated 也包含提前关闭的部分响应。 */
    data class Snapshot(val text: String, val truncated: Boolean, val complete: Boolean)

    /**
     * 按事件 id 获取当前前缀；未采集或已回收返回 null。
     * 空文本且未 complete 表示正文尚未读取，空文本且 complete 表示空响应。
     * 解码在锁外完成，调用方应只在复制操作时调用。
     */
    fun snapshot(eventId: String): Snapshot? {
        val snapshot = synchronized(entries) {
            val entry = entries[eventId] ?: return null
            RawSnapshot(
                entry.prefix?.toByteArray() ?: ByteArray(0), entry.charset,
                entry.truncated, entry.complete
            )
        }
        // Decode only our bounded local copy; OkHttp applies its own BOM precedence and charset rules.
        val text = snapshot.bytes.toResponseBody(
            "text/plain; charset=${snapshot.charset.name()}".toMediaType()
        ).string()
        return Snapshot(text, snapshot.truncated, snapshot.complete)
    }

    /** 释放所有响应；在途旧流继续被业务读取也不会重新加入缓存。 */
    fun clear() = synchronized(entries) {
        generation++
        entries.values.forEach { it.token.active = false }
        entries.clear()
    }

    /** 仅包装当前代次的文本 MIME；元信息读取和包装本身不读取正文。 */
    internal fun capture(
        eventId: String,
        body: ResponseBody,
        responseGeneration: Long = generationTicket()
    ): ResponseBody {
        val type = body.contentType() ?: return body
        if (!isText(type)) return body
        val charset = runCatching { type.charset(Charsets.UTF_8) }.getOrNull() ?: Charsets.UTF_8
        val length = body.contentLength()
        val token = Token(eventId)
        synchronized(entries) {
            if (responseGeneration != generation) return body
            entries.remove(eventId)?.token?.active = false
            entries[eventId] = Entry(token, charset, length)
            while (entries.size > MAX_RESPONSES) {
                val iterator = entries.entries.iterator()
                val evicted = iterator.next().value
                iterator.remove()
                evicted.token.active = false
            }
        }
        return object : ResponseBody() {
            private val capturedSource by lazy(LazyThreadSafetyMode.NONE) {
                object : ForwardingSource(body.source()) {
                    // Source reads are serial; keep progress here without retaining the cached Entry.
                    private var observedBytes = 0L
                    private var capturedBytes = 0
                    private var complete = length == 0L
                    private var truncated = false

                    override fun read(sink: Buffer, byteCount: Long): Long {
                        val read = super.read(sink, byteCount)
                        if (!token.active || read == 0L) return read
                        // A diagnostic failure must never replace bytes or a network exception.
                        runCatching {
                            val count = if (read > 0L) {
                                observedBytes += read
                                minOf(read, (MAX_RESPONSE_BYTES - capturedBytes).toLong())
                            } else {
                                0L
                            }
                            val nowComplete = read == -1L ||
                                (length >= 0L && observedBytes >= length)
                            val nowTruncated = truncated || read > count
                            // Once the prefix is full, publish only state transitions, not every read.
                            if (count > 0L || nowComplete != complete || nowTruncated != truncated) {
                                append(token, sink, read, count, nowComplete, nowTruncated)
                                capturedBytes += count.toInt()
                                complete = nowComplete
                                truncated = nowTruncated
                            }
                        }
                        return read
                    }

                    override fun close() {
                        try {
                            super.close()
                        } finally {
                            runCatching { finish(token) }
                        }
                    }
                }.buffer()
            }
            override fun contentType() = body.contentType()
            override fun contentLength() = body.contentLength()
            override fun source() = capturedSource
        }
    }

    private fun append(
        token: Token,
        sink: Buffer,
        read: Long,
        count: Long,
        complete: Boolean,
        truncated: Boolean
    ) = synchronized(entries) {
        if (!token.active) return@synchronized
        val entry = entries[token.eventId]?.takeIf { it.token === token } ?: return@synchronized
        if (count > 0L) {
            val prefix = entry.prefix ?: PrefixBuffer(
                if (entry.length >= 0L) {
                    minOf(entry.length.coerceAtLeast(1L), MAX_RESPONSE_BYTES.toLong()).toInt()
                } else {
                    count.toInt()
                }
            ).also { entry.prefix = it }
            // OutputStream copy avoids sharing/mutating the business buffer's segments.
            sink.copyTo(prefix, sink.size - read, count)
        }
        entry.truncated = truncated
        entry.complete = complete
    }

    private fun finish(token: Token) {
        if (!token.active) return
        synchronized(entries) {
            if (!token.active) return
            val entry = entries[token.eventId]?.takeIf { it.token === token } ?: return
            if (!entry.complete) entry.truncated = true
        }
    }

    private fun isText(type: MediaType): Boolean {
        val subtype = type.subtype
        if (subtype == "event-stream") return false
        return type.type == "text" || subtype.endsWith("+json") || subtype.endsWith("+xml") ||
            when (subtype) {
                "json", "xml", "javascript", "x-javascript", "ecmascript",
                "x-www-form-urlencoded" -> true
                else -> false
            }
    }

    // The append limit guarantees required <= MAX_RESPONSE_BYTES; cap doubling for odd lengths.
    private class PrefixBuffer(initialCapacity: Int) : ByteArrayOutputStream(initialCapacity) {
        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            val required = count + length
            if (required > buf.size) {
                buf = buf.copyOf(minOf(MAX_RESPONSE_BYTES, maxOf(required, buf.size * 2)))
            }
            super.write(bytes, offset, length)
        }
    }

    private class Token(val eventId: String) {
        @Volatile
        var active = true
    }
    private class Entry(val token: Token, val charset: Charset, val length: Long) {
        var prefix: ByteArrayOutputStream? = null
        var complete = length == 0L
        var truncated = false
    }
    private data class RawSnapshot(
        val bytes: ByteArray,
        val charset: Charset,
        val truncated: Boolean,
        val complete: Boolean
    )
}
