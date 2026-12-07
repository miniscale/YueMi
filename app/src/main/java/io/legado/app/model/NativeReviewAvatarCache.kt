package io.legado.app.model

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.LinkedHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * 原生评论头像的进程内缓存，只接收字面 HTTP(S) 地址，绝不进入可执行书源规则的图片链路。
 *
 * 所有卡片共享 4MiB 像素预算和有限元数据；同一地址合并下载，失败短暂记忆。每次下载
 * 最多 2MiB、5 秒，可见卡片补载最多等待 6 秒；排版仍受章节短预算限制。缓存持有头像强引用，
 * 绘制计划持弱引用；淘汰时交由 GC 释放，避免回收仍在绘制中的位图。
 */
object NativeReviewAvatarCache {
    internal const val MAX_CACHE_BYTES = 4 * 1024 * 1024
    private const val MAX_ENTRIES = 256
    private const val MAX_DOWNLOAD_BYTES = 2 * 1024 * 1024
    private const val MAX_EDGE = 192
    private const val SUCCESS_TTL_MS = 15 * 60_000L
    private const val FAILURE_TTL_MS = 5_000L
    private val locks = Array(32) { Mutex() }
    private val entries = LinkedHashMap<String, Entry>(32, 0.75f, true)
    private var pixelBytes = 0L
    private data class Entry(val bitmap: Bitmap?, val expiresAt: Long)

    // 独立客户端不引入书源请求头、选项、JavaScript 以及常规请求的 60 秒超时。
    private val client by lazy {
        OkHttpClient.Builder()
            .callTimeout(5_000, TimeUnit.MILLISECONDS)
            .connectTimeout(5_000, TimeUnit.MILLISECONDS)
            .readTimeout(5_000, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    /**
     * 仅接受字面 HTTP(S) 请求地址，拒绝书源规则语法及会触发隐式 URL 改写的输入。
     *
     * 同时限制长度、控制字符、空白字符和 URL 用户信息；不符合条件时返回 `null`。
     */
    internal fun literalUrl(raw: String): HttpUrl? {
        if (raw.length !in 1..4_096 || raw.any { it.isWhitespace() || it.code < 32 || it in "{}\"\\" }) return null
        val schemeEnd = raw.indexOf("://")
        if (schemeEnd < 0 || raw.getOrNull(schemeEnd + 3) == '/' ||
            !raw.substring(0, schemeEnd).equals("https", true) && !raw.substring(0, schemeEnd).equals("http", true)
        ) return null
        return raw.toHttpUrlOrNull()?.takeIf { it.username.isEmpty() && it.password.isEmpty() }
    }

    /** 加载元数据允许的最多三个头像；整体超时前已成功取得的结果仍会保留。 */
    suspend fun loadAll(urls: List<String>): Map<String, Bitmap> = loadAll(urls, null)

    /** 可见卡片在正文显示后补载，使用独立预算，不阻塞排版。 */
    internal suspend fun loadVisible(urls: List<String>): Map<String, Bitmap> = loadAll(urls, null, 6_000)

    /** 章节预算耗尽后仍读取成功及失败缓存，冷缓存不再阻塞正文。 */
    internal suspend fun loadAll(
        urls: List<String>,
        budget: NativeReviewAvatarBudget?,
        waitMillis: Long = 1_200,
    ): Map<String, Bitmap> {
        currentCoroutineContext().ensureActive()
        val result = ConcurrentHashMap<String, Bitmap>()
        val missing = urls.distinct().take(3).filter { raw ->
            val url = literalUrl(raw) ?: return@filter false
            val entry = cached(url.toString()) ?: return@filter true
            entry.bitmap?.let { result[raw] = it }
            false
        }
        if (missing.isNotEmpty()) {
            val fetch: suspend () -> Unit = {
                coroutineScope {
                    missing.map { raw ->
                        async { load(raw)?.let { result[raw] = it } }
                    }.awaitAll()
                }
            }
            if (budget == null) withTimeoutOrNull(waitMillis) { fetch() } else budget.await(fetch)
        }
        currentCoroutineContext().ensureActive()
        return result.toMap()
    }

    /** 返回缓存或采样解码后的位图；加载失败返回 `null`，父协程取消会继续向上传递。 */
    suspend fun load(raw: String): Bitmap? = withContext(Dispatchers.IO) {
        val url = literalUrl(raw) ?: return@withContext null
        val key = url.toString()
        locks[(key.hashCode() and Int.MAX_VALUE) % locks.size].withLock {
            cached(key)?.let { return@withLock it.bitmap }
            currentCoroutineContext().ensureActive()
            val bytes = download(url)
            currentCoroutineContext().ensureActive()
            val bitmap = bytes?.let(::decode)
            try {
                currentCoroutineContext().ensureActive()
                store(key, bitmap)
                bitmap
            } catch (cancelled: CancellationException) {
                bitmap?.recycle()
                throw cancelled
            }
        }
    }

    private fun cached(key: String): Entry? = synchronized(entries) {
        val entry = entries[key] ?: return@synchronized null
        if (entry.expiresAt > SystemClock.elapsedRealtime() && entry.bitmap?.isRecycled != true) {
            entry
        } else {
            entries.remove(key)
            pixelBytes -= entry.bitmap?.allocationByteCount ?: 0
            null
        }
    }

    private fun store(key: String, bitmap: Bitmap?) = synchronized(entries) {
        entries.remove(key)?.let { pixelBytes -= it.bitmap?.allocationByteCount ?: 0 }
        entries[key] = Entry(bitmap, SystemClock.elapsedRealtime() + if (bitmap == null) FAILURE_TTL_MS else SUCCESS_TTL_MS)
        pixelBytes += bitmap?.allocationByteCount ?: 0
        val iterator = entries.entries.iterator()
        while (iterator.hasNext() && (pixelBytes > MAX_CACHE_BYTES || entries.size > MAX_ENTRIES)) {
            pixelBytes -= iterator.next().value.bitmap?.allocationByteCount ?: 0
            iterator.remove()
        }
    }

    private suspend fun download(url: HttpUrl): ByteArray? = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(Request.Builder().url(url).get().build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resume(null)
            }

            override fun onResponse(call: Call, response: Response) {
                val bytes = try {
                    response.use { boundedBody(it) }
                } catch (_: IOException) {
                    null
                } catch (_: OutOfMemoryError) {
                    null
                }
                // 先关闭响应再恢复协程，包括处理取消与恢复同时发生的竞态。
                if (continuation.isActive) continuation.resume(bytes)
            }
        })
    }

    private fun boundedBody(response: Response): ByteArray? {
        if (!response.isSuccessful) return null
        val body = response.body
        if (body.contentLength() > MAX_DOWNLOAD_BYTES) return null
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8_192)
        val input = body.byteStream()
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return output.toByteArray()
            if (output.size() + count > MAX_DOWNLOAD_BYTES) return null
            output.write(buffer, 0, count)
        }
    }

    private fun decode(bytes: ByteArray): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth !in 1..16_384 || bounds.outHeight !in 1..16_384 ||
            bounds.outWidth.toLong() * bounds.outHeight > 100_000_000L
        ) null else {
            var sample = 1
            while ((bounds.outWidth + sample - 1) / sample > MAX_EDGE ||
                (bounds.outHeight + sample - 1) / sample > MAX_EDGE
            ) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            })
        }
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    internal fun retainedBytes(): Long = synchronized(entries) { pixelBytes }

    internal fun clear() = synchronized(entries) {
        entries.clear()
        pixelBytes = 0
    }
}
