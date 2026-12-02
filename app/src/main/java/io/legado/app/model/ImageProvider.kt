package io.legado.app.model

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.Size
import androidx.collection.LruCache
import com.bumptech.glide.Glide
import com.bumptech.glide.load.resource.gif.GifDrawable
import io.legado.app.R
import io.legado.app.constant.AppLog.putDebug
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookSource
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.isEpub
import io.legado.app.help.book.isMobi
import io.legado.app.help.book.isPdf
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.NativeReviewCardSettings
import io.legado.app.model.localBook.EpubFile
import io.legado.app.model.localBook.MobiFile
import io.legado.app.model.localBook.PdfFile
import io.legado.app.utils.BitmapUtils
import io.legado.app.utils.FileUtils
import io.legado.app.utils.SvgUtils
import io.legado.app.utils.toastOnUi
import io.legado.app.model.ParagraphBubbleRenderer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.min

object ImageProvider {

    private val errorBitmap: Bitmap by lazy {
        BitmapFactory.decodeResource(appCtx.resources, R.drawable.image_loading_error)
    }

    private val gifFileCache = ConcurrentHashMap<String, Boolean>()

    /**
     * 缓存bitmap LruCache实现
     * filePath bitmap
     */
    private const val M = 1024 * 1024
    val cacheSize: Int
        get() {
            if (AppConfig.bitmapCacheSize !in 1..1024) {
                AppConfig.bitmapCacheSize = 50
            }
            return AppConfig.bitmapCacheSize * M
        }

    val bitmapLruCache = BitmapLruCache()

    class BitmapLruCache : LruCache<String, Bitmap>(cacheSize) {

        private var removeCount = 0

        val count get() = putCount() + createCount() - evictionCount() - removeCount

        override fun sizeOf(key: String, value: Bitmap): Int {
            return value.byteCount
        }

        override fun entryRemoved(
            evicted: Boolean,
            key: String,
            oldValue: Bitmap,
            newValue: Bitmap?
        ) {
            if (!evicted) {
                synchronized(this) {
                    removeCount++
                }
            }
            //错误图片不能释放,占位用,防止一直重复获取图片
            if (oldValue != errorBitmap) {
                // Preview snapshots hold this same monitor until compression has finished.
                synchronized(oldValue) {
                    if (!oldValue.isRecycled) oldValue.recycle()
                }
                //putDebug("ImageProvider: trigger bitmap recycle. URI: $filePath")
                //putDebug("ImageProvider : cacheUsage ${size()}bytes / ${maxSize()}bytes")
            }
        }

    }

    /**
     * 存储位图到缓存
     * @param key 键
     * @param bitmap 位图
     */
    fun put(key: String, bitmap: Bitmap) {
        ensureLruCacheSize(bitmap)
        bitmapLruCache.put(key, bitmap)
    }

    /** 原生卡片使用独立样式键；位图被淘汰后由不可变绘制计划重新生成。 */
    fun getNativeCard(plan: NativeReviewCardRenderer.Prepared): Bitmap? {
        getNotRecycled(plan.cacheKey)?.let { return it }
        return plan.render()?.also { put(plan.cacheKey, it) }
    }

    /** Native-only cards retain one measured placeholder variant; drawing never reparses metadata. */
    fun getNativeCardWithPlaceholder(plan: NativeReviewCardRenderer.Prepared): Bitmap =
        getNativeCard(plan) ?: plan.placeholderFallback?.let(::getNativeCard) ?: errorBitmap

    /**
     * 从缓存获取位图
     * @param key 键
     * @return 位图
     */
    fun get(key: String): Bitmap? {
        return bitmapLruCache[key]
    }

    /**
     * Writes an independent preview PNG for a cache-only image, such as a verification code.
     *
     * Call on IO and prefer the original file when one exists, to retain animation frames. The
     * bitmap stays owned by this cache; sharing its recycle monitor prevents eviction while it is
     * compressed. The caller owns [destination], including partial output on failure or cancellation.
     * Returns false for a miss, an evicted bitmap or the shared error placeholder.
     */
    fun writeSnapshot(key: String, destination: File): Boolean {
        val bitmap = bitmapLruCache[key] ?: return false
        return synchronized(bitmap) {
            if (bitmap.isRecycled || bitmap === errorBitmap) {
                false
            } else {
                FileOutputStream(destination).use { output ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
                }
            }
        }
    }

    /**
     * 从缓存移除位图
     * @param key 键
     * @return 被移除的位图
     */
    fun remove(key: String): Bitmap? {
        return bitmapLruCache.remove(key)
    }

    /**
     * 获取未回收的位图
     * @param key 键
     * @return 位图
     */
    private fun getNotRecycled(key: String): Bitmap? {
        val bitmap = bitmapLruCache[key] ?: return null
        if (bitmap.isRecycled) {
            bitmapLruCache.remove(key)
            return null
        }
        return bitmap
    }

    /**
     * 确保LRU缓存大小
     * @param bitmap 位图
     */
    private fun ensureLruCacheSize(bitmap: Bitmap) {
        val lruMaxSize = bitmapLruCache.maxSize()
        val lruSize = bitmapLruCache.size()
        val byteCount = bitmap.byteCount
        val size = if (byteCount > lruMaxSize) {
            min(256 * M, (byteCount * 1.3).toInt())
        } else if (lruSize + byteCount > lruMaxSize && bitmapLruCache.count < 5) {
            min(256 * M, (lruSize + byteCount * 1.3).toInt())
        } else {
            lruMaxSize
        }
        if (size > lruMaxSize) {
            bitmapLruCache.resize(size)
        }
    }

    /** Native-only preview/export uses bounded PNG output and never evaluates a book-source rule. */
    private fun prepareNativeSource(src: String, width: Int, height: Int): NativeReviewCardRenderer.Prepared? {
        val settings = NativeReviewCardSettings.current()
        val metrics = appCtx.resources.displayMetrics
        val paint = android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textSize = android.util.TypedValue.applyDimension(
                android.util.TypedValue.COMPLEX_UNIT_SP, settings.legacyTextSize.toFloat(), metrics,
            )
        }
        val template = settings.template
        return NativeReviewCardRenderer.prepare(
            src, width.coerceIn(1, 8192), height.coerceIn(1, 32768), paint,
            io.legado.app.help.config.ReadBookConfig.textColor,
            io.legado.app.help.config.ReadBookConfig.bgMeanColor,
            template, isNightTheme = AppConfig.isNightTheme,
            typography = settings.typography, scaledDensity = metrics.scaledDensity,
            density = metrics.density,
        )
    }

    /**
     *缓存网络图片和epub图片
     */
    suspend fun cacheImage(
        book: Book,
        src: String,
        bookSource: BookSource?
    ): File {
        return withContext(IO) {
            val vFile = BookHelp.getImage(book, src)

            if (NativeReviewCard.isNativeSource(src)) {
                val plan = prepareNativeSource(src, 1080, 32768)
                    ?: throw NoStackTraceException("原生评论无法导出为单张图片，请在阅读页查看完整文字")
                return@withContext NativeReviewImageCache.write(vFile, plan.cacheKey) { staging ->
                    val bitmap = plan.render()
                        ?: throw NoStackTraceException("原生评论无法导出为单张图片，请在阅读页查看完整文字")
                    try {
                        FileOutputStream(staging).use { output ->
                            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                        }
                    } finally {
                        bitmap.recycle()
                    }
                }
            }

            // 拦截 dp: 协议，不进行任何下载操作
            if (src.startsWith("dp:", ignoreCase = true)) {
                return@withContext vFile
            }

            if (!BookHelp.isImageExist(book, src)) {
                val inputStream = when {
                    book.isEpub -> EpubFile.getImage(book, src)
                    book.isPdf -> PdfFile.getImage(book, src)
                    book.isMobi -> MobiFile.getImage(book, src)
                    else -> {
                        BookHelp.saveImage(bookSource, book, src)
                        null
                    }
                }
                inputStream?.use { input ->
                    val newFile = FileUtils.createFileIfNotExist(vFile.absolutePath)
                    FileOutputStream(newFile).use { output ->
                        input.copyTo(output)
                    }
                }
            }
            return@withContext vFile
        }
    }

    /**
     *获取图片宽度高度信息
     */
    suspend fun getImageSize(
        book: Book,
        src: String,
        bookSource: BookSource?
    ): Size {
        if (ParagraphBubbleRenderer.isBubbleSrc(src)) {
            return ParagraphBubbleRenderer.getSize(src)
        }

        // 拦截 dp: 协议，返回 0 尺寸
        if (src.startsWith("dp:", ignoreCase = true)) {
            return Size(0, 0)
        }

        val file = cacheImage(book, src, bookSource)
        val op = BitmapFactory.Options()
        // inJustDecodeBounds如果设置为true,仅仅返回图片实际的宽和高,宽和高是赋值给opts.outWidth,opts.outHeight;
        op.inJustDecodeBounds = true
        BitmapFactory.decodeFile(file.absolutePath, op)
        if (op.outWidth < 1 && op.outHeight < 1) {
            //svg size
            val size = SvgUtils.getSize(file.absolutePath)
            if (size != null) return size
            putDebug("ImageProvider: $src Unsupported image type")
            //file.delete() 重复下载
            return Size(errorBitmap.width, errorBitmap.height)
        }
        return Size(op.outWidth, op.outHeight)
    }

    suspend fun isGif(
        book: Book,
        src: String,
        bookSource: BookSource?
    ): Boolean {
        // 原生评论不读取图片文件头，也不下载虚拟协议。
        if (NativeReviewCard.isNativeSource(src)) return false
        // 拦截 dp: 协议
        if (src.startsWith("dp:", ignoreCase = true)) {
            return false
        }

        val file = cacheImage(book, src, bookSource)
        return isGifFile(file)
    }

    fun isGifFile(file: File): Boolean {
        return gifFileCache.getOrPut(file.absolutePath) {
            if (!file.exists() || file.length() < 6) {
                return@getOrPut false
            }
            kotlin.runCatching {
                FileInputStream(file).use { input ->
                    val header = ByteArray(6)
                    if (input.read(header) != header.size) {
                        false
                    } else {
                        val signature = String(header, Charsets.US_ASCII)
                        signature == "GIF87a" || signature == "GIF89a"
                    }
                }
            }.getOrDefault(false)
        }
    }

    private val gifCleanupHandler by lazy { Handler(Looper.getMainLooper()) }

    /** 持有 Glide 请求的使用权；关闭前调用方应先停止 drawable 并解除其视图回调。 */
    class GifResource internal constructor(
        val drawable: GifDrawable,
        private val release: () -> Unit,
    ) : Closeable {
        override fun close() = release()
    }

    /**
     * 加载可释放的 GIF，成功后由调用方关闭请求；失败或取消时仍由这里清理。
     *
     * 不直接 recycle drawable：归还 Glide 后仍可参与其正常缓存和引用计数。
     */
    suspend fun getGifDrawable(
        book: Book,
        src: String,
        width: Int,
        height: Int,
        bookSource: BookSource?
    ): GifResource? {
        val vFile = cacheImage(book, src, bookSource)
        if (!withContext(IO) { isGifFile(vFile) }) return null
        val manager = Glide.with(appCtx)
        val target = manager.asGif()
            .load(vFile)
            .submit(width.coerceAtLeast(1), height.coerceAtLeast(1))
        val released = AtomicBoolean(false)
        val release = {
            if (released.compareAndSet(false, true)) {
                // clear 完成请求同样会归还资源；FutureTarget.cancel 对已完成请求无效。
                gifCleanupHandler.post { manager.clear(target) }
            }
            Unit
        }
        var transferred = false
        try {
            val drawable = runInterruptible(IO) { target.get() }
            currentCoroutineContext().ensureActive()
            val resource = GifResource(drawable, release)
            transferred = true
            return resource
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        } finally {
            if (!transferred) release()
        }
    }

    /**
     *获取bitmap 使用LruCache缓存
     */
    fun getImage(
        book: Book,
        src: String,
        width: Int,
        height: Int? = null
    ): Bitmap {
        if (ParagraphBubbleRenderer.isBubbleSrc(src)) {
            val cacheKey = ParagraphBubbleRenderer.cacheKey(src, width, height)
            getNotRecycled(cacheKey)?.let { return it }
            return kotlin.runCatching {
                ParagraphBubbleRenderer.render(src, width, height)
                    ?: throw NoStackTraceException(appCtx.getString(R.string.error_decode_bitmap))
            }.onSuccess {
                put(cacheKey, it)
            }.onFailure {
                //错误图片占位,防止重复获取
                put(cacheKey, errorBitmap)
            }.getOrDefault(errorBitmap)
        }

        if (NativeReviewCard.isNativeSource(src)) {
            val plan = prepareNativeSource(src, width, height ?: 32768) ?: return errorBitmap
            return getNativeCard(plan) ?: errorBitmap
        }

        // 拦截 dp: 协议，返回错误占位图
        if (src.startsWith("dp:", ignoreCase = true)) {
            return errorBitmap
        }

        //src为空白时 可能被净化替换掉了 或者规则失效
        if (book.getUseReplaceRule() && src.isBlank()) {
            book.setUseReplaceRule(false)
            appCtx.toastOnUi(R.string.error_image_url_empty)
        }
        val vFile = BookHelp.getImage(book, src)
        if (!vFile.exists()) return errorBitmap
        //epub文件提供图片链接是相对链接，同时阅读多个epub文件，缓存命中错误
        //bitmapLruCache的key同一改成缓存文件的路径
        val cacheBitmap = getNotRecycled(vFile.absolutePath)
        if (cacheBitmap != null) return cacheBitmap
        return kotlin.runCatching {
            val bitmap = BitmapUtils.decodeBitmap(vFile.absolutePath, width, height)
                ?: SvgUtils.createBitmap(vFile.absolutePath, width, height)
                ?: throw NoStackTraceException(appCtx.getString(R.string.error_decode_bitmap))
            put(vFile.absolutePath, bitmap)
            bitmap
        }.onFailure {
            //错误图片占位,防止重复获取
            put(vFile.absolutePath, errorBitmap)
        }.getOrDefault(errorBitmap)
    }

    /**
     * 清除缓存
     */
    fun clear() {
        bitmapLruCache.evictAll()
    }

}
