package io.legado.app.help.glide

import com.bumptech.glide.Priority
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.HttpException
import com.bumptech.glide.load.Options
import com.bumptech.glide.load.data.DataFetcher
import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.util.ContentLengthInputStream
import com.script.rhino.runScriptWithContext
import io.legado.app.data.entities.BaseSource
import io.legado.app.data.entities.BookSource
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.book.BookHelp
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.http.addHeaders
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.http.okHttpClientManga
import io.legado.app.help.source.SourceHelp
import io.legado.app.model.ReadManga
import io.legado.app.model.ImageProvider
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.utils.ImageUtils
import io.legado.app.utils.isWifiConnect
import io.legado.app.utils.printOnDebug
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.Call
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import splitties.init.appCtx
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap


/**
 * 将书源解析后的图片请求接入 Glide；漫画复用书籍缓存，封面沿用网络流及解密路径。
 * HTTP 非成功或解密无结果时，仅封面地址加入进程内失败集合；请求回调 onFailure 收到的 IO 异常
 * 原样交给 Glide，解密阶段的读取或脚本异常则按解密失败处理。
 * 流与响应体在 [cleanup] 中关闭，取消请求同时取消关联的解密协程。
 */
class OkHttpStreamFetcher(
    private val url: GlideUrl,
    private val options: Options,
) :
    DataFetcher<InputStream>, okhttp3.Callback {
    private var stream: InputStream? = null
    private var responseBody: ResponseBody? = null
    private var callback: DataFetcher.DataCallback<in InputStream>? = null
    private var source: BaseSource? = null
    private val resourceLock = Any()
    private val manga = options.get(OkHttpModelLoader.mangaOption) == true
    private val mangaBook = options.get(OkHttpModelLoader.mangaBookOption)
    private val coroutineContext = SupervisorJob()
    private val coroutineScope = CoroutineScope(coroutineContext)
    private lateinit var analyzedUrl: GlideUrl
    @Volatile
    private var cancelled = false
    @Volatile
    private var fromBookCache = false

    @Volatile
    private var call: Call? = null

    companion object {
        /**
         * 曾遇到 HTTP 非成功或解密无结果的封面地址：本进程内再次命中时跳过加载。
         *
         * 必须线程安全：Glide 在多个工作线程上并发跑请求，非线程安全的 HashSet 并发写入
         * 可能把桶链写坏，之后的 contains 会一直循环（加载线程被卡死、图片再也加载不出来）。
         */
        private val failUrl: MutableSet<String> =
            Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    }

    override fun loadData(priority: Priority, callback: DataFetcher.DataCallback<in InputStream>) {
        synchronized(resourceLock) {
            if (cancelled) return
            this.callback = callback
        }
        if (manga && mangaBook != null) {
            // 显示、预取和离线下载共用书籍缓存及其下载锁，不再另发一套 Glide 网络请求。
            Coroutine.async(coroutineScope, executeContext = IO) {
                try {
                    val forceReload = options.get(OkHttpModelLoader.mangaForceReloadOption) == true
                    val cached = if (forceReload) null else BookHelp.resolveUsableImage(mangaBook, url.toString())
                    fromBookCache = cached != null
                    val loadOnlyWifi = options.get(OkHttpModelLoader.loadOnlyWifiOption) == true
                    if (!fromBookCache && !url.toString().startsWith("data:") &&
                        loadOnlyWifi && !appCtx.isWifiConnect
                    ) {
                        throw NoStackTraceException("只在wifi加载图片")
                    }
                    val bookSource = options.get(OkHttpModelLoader.mangaSourceOption)
                        ?: (options.get(OkHttpModelLoader.sourceOriginOption)
                        ?.let { SourceHelp.getSource(it) } as? BookSource
                        )
                    val file = cached ?: ImageProvider.cacheImage(mangaBook, url.toString(), bookSource, forceReload)
                    currentCoroutineContext().ensureActive()
                    if (!file.isFile || file.length() == 0L) {
                        throw NoStackTraceException("漫画图片下载或解密失败")
                    }
                    val input = file.inputStream()
                    onStreamReady(input, file.length())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onLoadFailed(e)
                }
            }
            return
        }
        if (failUrl.contains(url.toStringUrl())) {
            onLoadFailed(NoStackTraceException("跳过加载失败的图片"))
            return
        }
        val loadOnlyWifi = options.get(OkHttpModelLoader.loadOnlyWifiOption) ?: false
        if (loadOnlyWifi && !appCtx.isWifiConnect) {
            onLoadFailed(NoStackTraceException("只在wifi加载图片"))
            return
        }

        options.get(OkHttpModelLoader.sourceOriginOption)?.let { sourceUrl ->
            source = SourceHelp.getSource(sourceUrl)
        }

        analyzedUrl = AnalyzeUrl(
            url.toString(),
            source = source,
            coroutineContext = coroutineContext
        ).getGlideUrl()

        val requestBuilder = Request.Builder().url(analyzedUrl.toStringUrl())
        requestBuilder.addHeaders(analyzedUrl.headers)
        val request: Request = requestBuilder.build()
        val requestCall = if (manga) {
            okHttpClientManga.newCall(request)
        } else {
            okHttpClient.newCall(request)
        }
        synchronized(resourceLock) {
            if (cancelled) {
                requestCall.cancel()
                return
            }
            call = requestCall
        }
        requestCall.enqueue(this)
    }

    override fun cleanup() {
        val owned = synchronized(resourceLock) {
            cancelled = true
            callback = null
            (stream to responseBody).also {
                stream = null
                responseBody = null
            }
        }
        call?.cancel()
        coroutineContext.cancel()
        kotlin.runCatching { owned.first?.close() }
        owned.second?.close()
    }

    override fun cancel() {
        cleanup()
    }

    override fun getDataClass(): Class<InputStream> {
        return InputStream::class.java
    }

    override fun getDataSource(): DataSource {
        return if (fromBookCache) DataSource.LOCAL else DataSource.REMOTE
    }

    override fun onFailure(call: Call, e: IOException) {
        onLoadFailed(e)
    }

    override fun onResponse(call: Call, response: Response) {
        val body = response.body
        synchronized(resourceLock) {
            if (cancelled) {
                response.close()
                return
            }
            responseBody = body
        }
        if (!response.isSuccessful) {
            if (!manga) {
                failUrl.add(url.toStringUrl())
            }
            onLoadFailed(HttpException(response.message, response.code))
            return
        }
        if (ImageUtils.skipDecode(source, !manga)) {
            onStreamReady(body.byteStream(), body.contentLength())
            return
        }
        Coroutine.async(coroutineScope, executeContext = IO) {
            // 读流/解密必须保证回调 Glide：协程块里抛出的异常会被 Coroutine 记录后吞掉，
            // 不回调的话 Glide 的请求会永远停在 pending（表现为封面上一直显示占位图，
            // 而同一张图在新发起的请求里是正常的）
            val decodeResult = runCatching {
                runScriptWithContext(coroutineContext) {
                    if (manga) {
                        ImageUtils.decode(
                            url.toString(),
                            body.bytes(),
                            isCover = false,
                            source,
                            ReadManga.book
                        )?.inputStream()
                    } else {
                        ImageUtils.decode(
                            analyzedUrl.toStringUrl(), body.byteStream(),
                            isCover = true, source
                        )
                    }
                }
            }.onFailure {
                it.printOnDebug()
            }.getOrNull()
            onStreamReady(decodeResult, body.contentLength())
        }
    }

    private fun onLoadFailed(error: Exception) {
        val target = synchronized(resourceLock) { callback.takeUnless { cancelled } }
        // Glide 取消时可能持有自己的锁，不能在资源锁内反向调用它。
        if (!cancelled) target?.onLoadFailed(error)
    }

    private fun onStreamReady(inputStream: InputStream?, originalLength: Long) {
        if (inputStream == null) {
            if (!cancelled && !manga) {
                failUrl.add(url.toStringUrl())
            }
            onLoadFailed(NoStackTraceException("封面二次解密失败"))
            return
        }
        val contentLength = if (inputStream is ByteArrayInputStream) inputStream.available().toLong() else originalLength
        val managedStream = ContentLengthInputStream.obtain(inputStream, contentLength)
        val target = synchronized(resourceLock) {
            callback.takeUnless { cancelled }?.also { stream = managedStream }
        }
        if (target == null) {
            managedStream.close()
            return
        }
        // 交付前取消会由 cleanup 关闭已发布的流；Glide 也会忽略已取消请求的迟到回调。
        if (!cancelled) target.onDataReady(managedStream)
    }

}
