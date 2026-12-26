package io.legado.app.model

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.util.Size
import androidx.collection.LruCache
import com.bumptech.glide.Glide
import com.bumptech.glide.load.resource.gif.GifDrawable
import com.caverock.androidsvg.SVG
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
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.min

/**
 * 统一管理书籍图片的获取、解码、缓存与预览导出。
 *
 * 网络图片和本地书籍图片先按书籍资源规则解析为文件，再解码并放入按位图字节数计量的 LRU 缓存；
 * 原生评论卡片、段评气泡及受限 SVG 则走各自的渲染路径，避免将虚拟协议或不可信内容交给普通下载流程。
 */
object ImageProvider {

    private val errorBitmap: Bitmap by lazy {
        BitmapFactory.decodeResource(appCtx.resources, R.drawable.image_loading_error)
    }

    private val gifFileCache = object : LruCache<String, Boolean>(512) {}

    private const val M = 1024 * 1024
    val cacheSize: Int
        get() {
            if (AppConfig.bitmapCacheSize !in 1..1024) {
                AppConfig.bitmapCacheSize = 50
            }
            return AppConfig.bitmapCacheSize * M
        }

    val bitmapLruCache = BitmapLruCache()

    /**
     * 按位图字节数计量的 LRU 缓存，拥有所存位图并在移除、替换或淘汰时回收。
     * 全局共享的错误占位图不回收；读取缓存不会转移位图所有权。
     */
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
            // errorBitmap 是全局共享的错误占位图，不能随缓存淘汰回收，否则后续失败占位也会失效。
            if (oldValue != errorBitmap) {
                // 预览导出会持有同一把位图监视器直至压缩结束，避免导出过程中被淘汰并回收。
                synchronized(oldValue) {
                    if (!oldValue.isRecycled) oldValue.recycle()
                }
            }
        }

    }

    /**
     * 将位图交由缓存管理；调用方不得自行回收，替换或淘汰缓存项时会回收旧位图。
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

    /** 原生卡片预留已测量的占位变体；绘制阶段不再解析元数据，渲染失败时依次回退到占位卡和错误图。 */
    fun getNativeCardWithPlaceholder(plan: NativeReviewCardRenderer.Prepared): Bitmap =
        getNativeCard(plan) ?: plan.placeholderFallback?.let(::getNativeCard) ?: errorBitmap

    /**
     * 直接读取缓存位图，不检查是否已回收；返回值仍归缓存所有，调用方不得自行回收。
     */
    fun get(key: String): Bitmap? {
        return bitmapLruCache[key]
    }

    /**
     * 为验证码等仅存在于位图缓存中的图片写出独立的 PNG 预览文件。
     *
     * 调用方应在 IO 线程执行；需要保留动画帧时应通过 [previewFile] 获取原文件。
     * 缓存仍拥有位图，压缩期间持有与回收逻辑相同的监视器，防止位图被同时回收。
     * [destination] 及失败或取消时可能留下的不完整文件均由调用方管理。
     * 缓存未命中、位图已回收或命中共享错误占位图时返回 false；文件写入异常向上传递。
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
     * 返回普通图片的原始文件，保留动画帧；这里只定位文件，不负责下载或保证文件存在。
     *
     * 原生卡片、气泡等生成资源及 SVG 返回 null，由调用方通过 [writePreviewSnapshot] 栅格化。
     */
    suspend fun previewFile(book: Book, src: String): File? = withContext(IO) {
        if (ReaderImagePreviewSource.needsSnapshot(src)) return@withContext null
        val file = BookHelp.resolveImage(book, src) ?: return@withContext null
        if (isPreviewSvg(file)) null else file
    }

    /**
     * 将阅读页资源写为独立 PNG 快照，文件由调用方管理。
     *
     * 原生评论、段评气泡及内联 SVG 按预览规格渲染；普通文件若为 SVG 则读取后栅格化，
     * 否则按 [src] 键调用 [writeSnapshot] 导出缓存位图，不复用或重新解码普通原图。
     * 新渲染位图写出后回收；缓存位图仍归缓存所有。无法取得内容时返回 false，
     * 渲染或写入异常向上传递，失败时可能留下不完整的目标文件。
     */
    suspend fun writePreviewSnapshot(book: Book?, src: String, destination: File): Boolean = withContext(IO) {
        val image = ReaderImagePreviewSource.imagePart(src)
        val bitmap = when {
            NativeReviewCard.isNativeSource(src) -> prepareNativeSource(src, 1080, 32768)?.render()
                ?: throw NoStackTraceException("原生评论无法导出为单张图片，请在阅读页查看完整文字")
            image.startsWith("dp:", true) -> {
                val bubble = ReaderImagePreviewSource.imagePart(ParagraphBubbleSource.parse(src).renderSrc)
                renderPreviewSvg(ParagraphBubbleRenderer.renderSvg(bubble))
            }
            ParagraphBubbleRenderer.isBubbleSrc(image) -> renderPreviewSvg(ParagraphBubbleRenderer.renderSvg(image))
            image.startsWith("data:image/svg+xml", true) -> {
                val settings = NativeReviewCardSettings.current()
                val mode = NativeReviewCardDisplayPolicy.resolve(src, settings.showTypes, settings.convertLegacySvg)
                val native = if (mode == NativeReviewCardDisplayPolicy.Mode.NATIVE) {
                    prepareNativeSource(src, 1080, 32768)?.render()
                } else null
                native ?: run {
                    val svg = ReaderImagePreviewSource.svgText(src) ?: return@withContext false
                    renderPreviewSvg(svg)
                }
            }
            else -> {
                val file = book?.let { BookHelp.resolveImage(it, src) }
                if (file != null && isPreviewSvg(file)) {
                    if (file.length() > WebSvgImage.MAX_BYTES) return@withContext false
                    renderPreviewSvg(file.readText())
                } else return@withContext writeSnapshot(src, destination)
            }
        } ?: return@withContext false
        try {
            FileOutputStream(destination).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            bitmap.recycle()
        }
    }

    private fun renderPreviewSvg(svg: String): Bitmap? {
        // 复用静态 SVG 白名单；预览不加载外部引用，也不执行点击代码。
        val safe = WebSvgImage.selfContained(svg) { null }
        val document = SVG.getFromString(safe)
        val viewBox = document.documentViewBox
        val width = document.documentWidth.takeIf { it > 0 } ?: viewBox?.width() ?: return null
        val height = document.documentHeight.takeIf { it > 0 } ?: viewBox?.height() ?: return null
        val (rasterWidth, rasterHeight) = ReaderImagePreviewSource.rasterSize(width, height) ?: return null
        if (viewBox == null) document.setDocumentViewBox(0f, 0f, width, height)
        document.setDocumentWidth("100%")
        document.setDocumentHeight("100%")
        val bitmap = Bitmap.createBitmap(rasterWidth, rasterHeight, Bitmap.Config.ARGB_8888)
        try {
            document.renderToCanvas(Canvas(bitmap))
            return bitmap
        } catch (error: Throwable) {
            bitmap.recycle()
            throw error
        }
    }

    private fun isPreviewSvg(file: File): Boolean = file.isFile && file.inputStream().use { input ->
        val prefix = ByteArray(4096)
        val count = input.read(prefix)
        count > 0 && ReaderImagePreviewSource.isSvgPrefix(prefix.decodeToString(0, count))
    }

    /**
     * 移除缓存项，并通过缓存回调回收其位图（共享错误占位图除外）。
     *
     * @return 原缓存位图或 null；非占位图返回时已回收，不表示向调用方转移可用位图的所有权。
     */
    fun remove(key: String): Bitmap? {
        return bitmapLruCache.remove(key)
    }

    /**
     * 查询缓存中的可用位图；未命中返回 null，发现已回收项时会将其从缓存移除。
     * 返回的位图仍由缓存持有，调用方不得回收。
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
     * 单图超出现有容量，或加入后超容且缓存计数不足 5 时，预留约 30% 余量扩容，候选上限为 256 MiB。
     * 仅在候选容量大于现有上限时调整，因此只增不减，也不会压低已配置的更大容量。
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

    /** 为原生评论预览或导出准备尺寸受限的绘制计划，不执行书源规则。 */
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
     * 在 IO 上下文准备书籍图片缓存文件：EPUB、PDF、MOBI 从本地书籍提取，其余交给书源保存。
     * 原生评论按绘制计划和样式键生成 PNG；dp: 只返回目标路径，不下载，也不保证文件存在。
     * 普通资源已有缓存时直接复用；返回文件路径不代表提取器一定提供了内容。
     */
    suspend fun cacheImage(
        book: Book,
        src: String,
        bookSource: BookSource?,
        forceReload: Boolean = false,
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

            if (src.startsWith("data:") || (!book.isEpub && !book.isPdf && !book.isMobi)) {
                val file = BookHelp.saveImage(bookSource, book, src, forceReload = forceReload)
                if (forceReload && file == null) throw NoStackTraceException("图片重新下载失败")
                return@withContext file ?: vFile
            }

            // 本地提取也复用托管实际文件；托管文件不能作为普通 writer 目标。
            BookHelp.resolveUsableImage(book, src)?.let { return@withContext it }

            run {
                val inputStream = when {
                    book.isEpub -> EpubFile.getImage(book, src)
                    book.isPdf -> PdfFile.getImage(book, src)
                    book.isMobi -> MobiFile.getImage(book, src)
                    else -> null
                }
                inputStream?.use { input ->
                    BookHelp.writeImage(book, src, input)
                }
            }
            return@withContext vFile
        }
    }

    /**
     * 获取图片尺寸：气泡直接测量，dp: 返回零尺寸；其余先准备缓存，再探测位图或 SVG 尺寸。
     * 无法识别格式时使用错误占位图的尺寸。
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
        // 只探测尺寸并填充 outWidth、outHeight，不分配像素位图。
        op.inJustDecodeBounds = true
        BitmapFactory.decodeFile(file.absolutePath, op)
        if (op.outWidth < 1 && op.outHeight < 1) {
            // 位图解码器无法识别时，再尝试读取 SVG 尺寸。
            val size = SvgUtils.getSize(file.absolutePath)
            if (size != null) return size
            putDebug("ImageProvider: $src Unsupported image type")
            // 保留无法识别的文件，避免后续反复下载。
            return Size(errorBitmap.width, errorBitmap.height)
        }
        return Size(op.outWidth, op.outHeight)
    }

    /** 原生评论与 dp: 直接视为非 GIF；其他资源先准备缓存文件，再检查文件头。 */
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

    /** 按 GIF 文件头判断，读取失败视为非 GIF；结果按绝对路径缓存，文件内容变化不会自动失效。 */
    fun isGifFile(file: File): Boolean {
        val path = file.absolutePath
        gifFileCache[path]?.let { return it }
        val isGif = run {
            if (!file.exists() || file.length() < 6) {
                return@run false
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
        gifFileCache.put(path, isGif)
        return isGif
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
     * 获取阅读页位图：气泡和原生评论按各自绘制规则缓存，普通图片从已有文件解码，不负责下载。
     * 普通图片解码失败会缓存错误占位图；返回值由缓存或全局占位持有，调用方不得自行回收。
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
                // 缓存错误占位图，避免下一次读取时重复渲染失败资源。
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

        // 启用替换规则但地址为空时，可能是规则净化后移除了地址或规则配置失效；清除标记并提示用户。
        if (book.getUseReplaceRule() && src.isBlank()) {
            book.setUseReplaceRule(false)
            appCtx.toastOnUi(R.string.error_image_url_empty)
        }
        val vFile = BookHelp.getImage(book, src)
        if (!vFile.exists()) return errorBitmap
        // 普通图片统一以缓存文件绝对路径为键，避免不同 EPUB 中相同相对链接串图。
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
     * 清空位图 LRU 并回收非占位位图；不清除磁盘图片或 GIF 文件头判断缓存。
     */
    fun clear() {
        bitmapLruCache.evictAll()
    }

}
