package io.legado.app.help.book

import android.graphics.BitmapFactory
import android.os.ParcelFileDescriptor
import androidx.documentfile.provider.DocumentFile
import com.script.rhino.RhinoInterruptError
import com.script.rhino.runScriptWithContext
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.constant.AppPattern.noWordCountRegex
import io.legado.app.constant.EventBus
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.help.config.AppConfig
import io.legado.app.help.exoplayer.ExoPlayerHelper
import io.legado.app.help.glide.progress.ProgressManager
import io.legado.app.help.glide.progress.ProgressResponseBody
import io.legado.app.model.CacheBook
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.model.localBook.LocalBook
import io.legado.app.utils.ArchiveUtils
import io.legado.app.utils.FileUtils
import io.legado.app.utils.ImageUtils
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.StringUtils
import io.legado.app.utils.SvgUtils
import io.legado.app.utils.UrlUtil
import io.legado.app.utils.createFileIfNotExist
import io.legado.app.utils.exists
import io.legado.app.utils.externalFiles
import io.legado.app.utils.getFile
import io.legado.app.utils.isContentScheme
import io.legado.app.utils.onEachParallel
import io.legado.app.utils.postEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import splitties.init.appCtx
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipFile
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 书籍缓存与章节内容的公共入口。
 * 文本、图片和 EPUB 副本分别落盘，音视频完整性由媒体缓存判定；清单用于找回历史章节信息。
 * 多数文件和数据库操作为同步调用，调用方应按场景安排执行线程。
 */
@Suppress("unused", "ConstPropertyName")
object BookHelp {
    private val downloadDir: File = appCtx.externalFiles
    private const val cacheFolderName = "book_cache"
    private const val cacheImageFolderName = "images"
    private const val cacheEpubFolderName = "epub"
    private val imageDownloads = ImageDownloadCoordinator()

    val cachePath = FileUtils.getPath(downloadDir, cacheFolderName)

    /**
     * 单本书的缓存目录
     */
    fun getCacheDir(book: Book): File {
        return downloadDir.getFile(cacheFolderName, book.getFolderName())
    }

    /**
     * 停止缓存任务并释放媒体缓存目录锁后删除全部书籍缓存，最后使内存清单失效。
     */
    fun clearCache() {
        try {
            //先停缓存任务，再释放 media3 缓存实例（实例持有目录锁），最后删目录
            CacheBook.close()
            ExoPlayerHelper.releaseAllBookCaches()
            ManagedChapterCache.clearAll(File(cachePath))
        } finally {
            CacheManifestHelper.clearMemoryCache()
        }
    }

    /**
     * 停止该书的缓存任务、释放媒体缓存并删除目录；无论删除是否成功都使清单快照失效。
     */
    fun clearCache(book: Book) {
        val cacheDir = getCacheDir(book)
        try {
            CacheBook.cacheBookMap[book.bookUrl]?.stop()
            ExoPlayerHelper.releaseBookCaches(book)
            ManagedChapterCache.deleteBook(cacheDir)
        } finally {
            CacheManifestHelper.invalidateCacheDir(cacheDir)
        }
    }

    /**
     * 书名或地址改变后迁移缓存目录；移动前释放旧目录的媒体缓存实例，最后失效两侧清单。
     */
    fun updateCacheFolder(oldBook: Book, newBook: Book) {
        val oldFolderName = oldBook.getFolderNameNoCache()
        val newFolderName = newBook.getFolderNameNoCache()
        if (oldFolderName == newFolderName) return
        val oldFolderPath = FileUtils.getPath(
            downloadDir,
            cacheFolderName,
            oldFolderName
        )
        val newFolderPath = FileUtils.getPath(
            downloadDir,
            cacheFolderName,
            newFolderName
        )
        try {
            //整个目录要挪走：先释放旧路径的缓存实例，否则新路径会再建一个实例指向同一物理目录
            ExoPlayerHelper.releaseBookMediaCacheOf(File(oldFolderPath))
            ManagedChapterCache.withLock {
                ManagedChapterCache.invalidate(File(oldFolderPath))
                ManagedChapterCache.invalidate(File(newFolderPath))
                FileUtils.move(oldFolderPath, newFolderPath)
            }
        } finally {
            CacheManifestHelper.invalidateCacheDir(File(oldFolderPath))
            CacheManifestHelper.invalidateCacheDir(File(newFolderPath))
        }
    }

    /**
     * 编辑页专用的可补偿迁移；数据库校验通过后调用，提交失败时执行返回的恢复操作。
     * 使用独立入口，避免改变换源等存量调用方的迁移策略。
     */
    fun migrateEditCacheFolder(oldBook: Book, newBook: Book): () -> Unit {
        val root = File(downloadDir, cacheFolderName)
        val oldDir = File(root, oldBook.getFolderNameNoCache())
        val newDir = File(root, newBook.getFolderNameNoCache())
        // media3 可能等待目录锁，先在文件门外释放；锁内仅移动目录并撤销旧代际。
        ExoPlayerHelper.releaseBookMediaCacheOf(oldDir)
        val rollback = ManagedChapterCache.withLock {
            ManagedChapterCache.invalidate(oldDir)
            ManagedChapterCache.invalidate(newDir)
            BookEditCacheMigration.move(
                oldDir,
                newDir,
                release = {},
                invalidate = { CacheManifestHelper.invalidateCacheDir(it) }
            )
        }
        return {
            ExoPlayerHelper.releaseBookMediaCacheOf(newDir)
            ManagedChapterCache.withLock {
                ManagedChapterCache.invalidate(oldDir)
                ManagedChapterCache.invalidate(newDir)
                rollback()
            }
        }
    }

    /**
     * 创建目录刷新时的章节缓存迁移器
     */
    fun createChapterCacheMigrator(
        book: Book,
        oldChapters: List<BookChapter>
    ): ChapterCacheMigrator {
        return ChapterCacheMigrator(
            FileUtils.getPath(downloadDir, cacheFolderName, book.getFolderName()),
            oldChapters
        )
    }

    /**
     * 清除已删除书的缓存 解压缓存
     */
    suspend fun clearInvalidCache() {
        withContext(IO) {
            val bookFolderNames = hashSetOf<String>()
            val originNames = hashSetOf<String>()
            appDb.bookDao.all.forEach {
                clearComicCache(it)
                bookFolderNames.add(it.getFolderName())
                if (it.isEpub) originNames.add(it.originName)
            }
            downloadDir.getFile(cacheFolderName)
                .listFiles()?.forEach { bookFile ->
                    //有缓存清单说明是"书已从书架删除、只剩缓存"的目录：
                    //缓存管理页还要靠它列出这书并支持"加入书架/使用缓存"，不能当无效缓存清掉
                    if (!bookFolderNames.contains(bookFile.name) &&
                        !CacheManifestHelper.hasManifest(bookFile)
                    ) {
                        try {
                            //删目录前先放掉 media3 缓存实例，否则实例会一直指向已删除的目录
                            ExoPlayerHelper.releaseBookMediaCacheOf(bookFile)
                            ManagedChapterCache.deleteBook(bookFile)
                        } finally {
                            CacheManifestHelper.invalidateCacheDir(bookFile)
                        }
                    }
                }
            downloadDir.getFile(cacheEpubFolderName)
                .listFiles()?.forEach { epubFile ->
                    if (!originNames.contains(epubFile.name)) {
                        FileUtils.delete(epubFile.absolutePath)
                    }
                }
            FileUtils.delete(ArchiveUtils.TEMP_PATH)
            val filesDir = appCtx.filesDir
            FileUtils.delete("$filesDir/shareBookSource.json")
            FileUtils.delete("$filesDir/shareRssSource.json")
            FileUtils.delete("$filesDir/books.json")
        }
    }

    /**
     * 清除已经看过的漫画数据
     */
    private fun clearComicCache(book: Book) {
        //只处理漫画
        //为0的时候，不清除已缓存数据
        if (!book.isImage || AppConfig.imageRetainNum == 0) {
            return
        }
        //向前保留设定数量，向后保留预下载数量
        val startIndex = book.durChapterIndex - AppConfig.imageRetainNum
        val endIndex = book.durChapterIndex + AppConfig.preDownloadNum
        val chapterList = appDb.bookChapterDao.getChapterList(book.bookUrl, startIndex, endIndex)
        val imgNames = hashSetOf<String>()
        //获取需要保留章节的图片信息
        chapterList.forEach {
            val content = getContent(book, it)
            if (content != null) {
                val matcher = AppPattern.imgPattern.matcher(content)
                while (matcher.find()) {
                    val src = matcher.group(1) ?: continue

                    if (io.legado.app.model.NativeReviewCard.isNativeSource(src)) continue
                    // 跳过 dp 和 bubble 协议
                    if (src.startsWith("dp:", ignoreCase = true) || src.startsWith("bubble:", ignoreCase = true)) {
                        continue
                    }

                    val mSrc = NetworkUtils.getAbsoluteURL(it.url, src)
                    imgNames.add("${MD5Utils.md5Encode16(mSrc)}.${getImageSuffix(mSrc)}")
                }
            }
        }
        downloadDir.getFile(
            cacheFolderName,
            book.getFolderName(),
            cacheImageFolderName
        ).listFiles()?.forEach { imgFile ->
            if (!imgNames.contains(imgFile.name)) {
                ManagedChapterCache.deleteImage(getCacheDir(book), imgFile.name)
            }
        }
    }

    /**
     * 保存非空正文并发送保存事件；图片下载由其他调用点安排。
     * 在线阅读允许缓存失败，取消仍交给调用方。
     */
    suspend fun saveContent(
        bookSource: BookSource,
        book: Book,
        bookChapter: BookChapter,
        content: String
    ) {
        try {
            saveOfflineText(book, bookChapter, content)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            AppLog.put("保存正文失败 ${book.name} ${bookChapter.title}", e)
        }
    }

    /** 离线下载以写入成功为准，通知失败不能让已写入的章节重新下载。 */
    internal fun saveOfflineText(book: Book, bookChapter: BookChapter, content: String) {
        if (content.isEmpty() && !bookChapter.isVolume) throw IOException("正文为空")
        saveText(book, bookChapter, content)
        try {
            postEvent(EventBus.SAVE_CONTENT, Pair(book, bookChapter))
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            AppLog.put("正文已保存，通知失败", error)
        }
    }

    /**
     * 将非空正文写入章节缓存；在线文本且启用目录字数时，同步更新章节字数和数据库。
     * 字数统计先移除图片标签，再排除空白与零宽字符；空正文不覆盖已有缓存。
     */
    fun saveText(
        book: Book,
        bookChapter: BookChapter,
        content: String
    ) {
        if (content.isEmpty()) return
        // 保存文本
        val cacheDir = getCacheDir(book)
        ManagedChapterCache.withLock {
            ManagedChapterCache.invalidate(cacheDir)
            File(cacheDir, bookChapter.getFileName()).commitChapter { it.writeText(content) }
        }
        if (book.isOnLineTxt && AppConfig.tocCountWords) {
            // 先移除完整图片标签（包含段评图片数据），再过滤空白及零宽字符。
            val pureLength = AppPattern.imgPattern.matcher(content)
                .replaceAll("")
                .replace(noWordCountRegex, "")
                .length
            val wordCount = StringUtils.wordCountFormat(pureLength.toString())
            bookChapter.wordCount = wordCount
            appDb.bookChapterDao.upWordCount(bookChapter.bookUrl, bookChapter.url, wordCount)
        }
    }

    /**
     * 按正文出现顺序产生图片绝对地址；跳过 dp、bubble 本地协议，不去重。
     */
    fun flowImages(bookChapter: BookChapter, content: String): Flow<String> {
        return flow {
            val matcher = AppPattern.imgPattern.matcher(content)
            while (matcher.find()) {
                val src = matcher.group(1) ?: continue

                // 过滤掉本地的 dp 和 bubble 协议，不进行下载
                if (src.startsWith("dp:", ignoreCase = true) || src.startsWith("bubble:", ignoreCase = true)) {
                    continue
                }

                val mSrc = NetworkUtils.getAbsoluteURL(bookChapter.url, src)
                emit(mSrc)
            }
        }
    }

    /**
     * 按指定并发数收集正文图片地址并下载；所有子任务完成后才返回。
     */
    suspend fun saveImages(
        bookSource: BookSource,
        book: Book,
        bookChapter: BookChapter,
        content: String,
        concurrency: Int = AppConfig.threadCount
    ) = coroutineScope {
        flowImages(bookChapter, content).onEachParallel(concurrency) { mSrc ->
            saveImage(bookSource, book, mSrc, bookChapter)
        }.collect()
    }

    /**
     * 下载并按书源规则解密单张图片，按书籍缓存目标协调预取、显示和离线下载。
     * 漫画只保存可解码图片；文本保留错误数据避免重复请求。原生卡片和本地协议不落盘。
     * 返回可复用的实际文件；普通失败记录日志并返回 null，协程取消直接抛出。
     * [forceReload] 用于完整解码失败后的显式重试，成功下载前保留旧缓存。
     */
    suspend fun saveImage(
        bookSource: BookSource?,
        book: Book,
        src: String,
        chapter: BookChapter? = null,
        forceReload: Boolean = false,
    ): File? {
        // 原生卡片仅包含元数据，阅读时直接排版；PNG 在预览/导出时按需生成。
        if (io.legado.app.model.NativeReviewCard.isNativeSource(src)) return null
        // 跳过由本地渲染处理的 dp 和 bubble 协议
        if (src.startsWith("dp:", ignoreCase = true) || src.startsWith("bubble:", ignoreCase = true)) {
            return null
        }
        try {
            return imageDownloads.withLock(getImage(book, src).absolutePath) {
                if (!forceReload) {
                    resolveUsableImage(book, src)?.let {
                        if (src.startsWith("data:", ignoreCase = true)) {
                            runScriptWithContext(currentCoroutineContext()) {
                                ImageUtils.runDecodeRuleForSideEffect(src, bookSource, book)
                            }
                            currentCoroutineContext().ensureActive()
                        }
                        return@withLock it
                    }
                }
                val analyzeUrl = AnalyzeUrl(
                    src, source = bookSource, coroutineContext = currentCoroutineContext()
                )
                val bytes = if (book.isImage && !analyzeUrl.urlNoQuery.startsWith("data:")) {
                    downloadMangaImage(analyzeUrl, src)
                } else analyzeUrl.getByteArrayAwait()
                // 解密脚本可能原地修改密文，必须在执行前判断是否为成品图。
                val plainInline = src.startsWith("data:", ignoreCase = true) && ImageUtils.isImageBytes(bytes)
                val decoded = runScriptWithContext(currentCoroutineContext()) {
                    ImageUtils.decode(src, bytes, isCover = false, bookSource, book)
                        ?.also {
                            if (plainInline) ImageUtils.runDecodeRuleForSideEffect(src, bookSource, book)
                        }
                } ?: return@withLock null
                currentCoroutineContext().ensureActive()
                val valid = checkImage(decoded)
                if (!valid) {
                    AppLog.put("${book.name} ${chapter?.title} 图片 $src 下载错误 数据异常")
                }
                if (valid || !book.isImage) {
                    writeImage(book, src, decoded)
                    getImage(book, src)
                } else null
            }
        } catch (e: Throwable) {
            if (e is CancellationException) {
                throw e
            }
            if (e is RhinoInterruptError && e.cause is CancellationException) {
                throw e.cause as CancellationException
            }
            currentCoroutineContext().ensureActive()
            val msg = "${book.name} ${chapter?.title} 图片 $src 下载失败\n${e.localizedMessage}"
            AppLog.put(msg, e)
            return null
        }
    }

    /** 沿用书源请求参数和限速，响应头到达后的取消仍能中止读体；进度以原始图片地址分发。 */
    private suspend fun downloadMangaImage(analyzeUrl: AnalyzeUrl, src: String): ByteArray {
        val context = currentCoroutineContext()
        var responseCall: Call? = null
        return analyzeUrl.getResponseAwait { responseCall = it }.use { response ->
            val call = checkNotNull(responseCall)
            suspendCancellableCoroutine { continuation ->
                continuation.invokeOnCancellation { call.cancel() }
                try {
                    context.ensureActive()
                    val bytes = ProgressResponseBody(src, ProgressManager.LISTENER, response.body).bytes()
                    continuation.resume(bytes)
                } catch (error: Exception) {
                    continuation.resumeWithException(error)
                }
            }
        }
    }

    fun getImage(book: Book, src: String): File {
        return downloadDir.getFile(
            cacheFolderName,
            book.getFolderName(),
            cacheImageFolderName,
            "${MD5Utils.md5Encode16(src)}.${getImageSuffix(src)}"
        )
    }

    /** 只读图片解析：传统写入目标优先，其次才返回已提交托管图片。 */
    fun resolveImage(book: Book, src: String): File? = ManagedChapterCache.withLock {
        val legacy = getImage(book, src)
        if (legacy.exists()) return@withLock legacy
        val logicalName = legacy.name
        ManagedChapterCache.read(getCacheDir(book), ManagedChapterCache.Kind.IMAGE, logicalName)?.file
    }

    /** 缓存准备与漫画显示的共同入口；旧漫画坏图连同隐藏托管表示清理，文本错误缓存继续复用。 */
    internal fun resolveUsableImage(book: Book, src: String): File? = ManagedChapterCache.withLock {
        val file = resolveImage(book, src) ?: return@withLock null
        if (!book.isImage || (file.isFile && file.length() > 0 && checkImage(file))) {
            return@withLock file
        }
        deleteImageCache(book, getImage(book, src).name)
        null
    }

    /** 删除图片的全部协作表示，防止隐藏托管图片在坏图清理后复活。 */
    fun deleteImageCache(book: Book, logicalName: String) {
        ManagedChapterCache.deleteImage(getCacheDir(book), logicalName)
    }

    @Synchronized
    fun writeImage(book: Book, src: String, bytes: ByteArray) {
        val cacheDir = getCacheDir(book)
        ManagedChapterCache.withLock {
            ManagedChapterCache.invalidate(cacheDir)
            AtomicImageFile.write(getImage(book, src), bytes.inputStream())
        }
    }

    /** 本地书籍图片流的合作写入，避免把大图片先整体复制到内存。 */
    fun writeImage(book: Book, src: String, input: java.io.InputStream) {
        val cacheDir = getCacheDir(book)
        ManagedChapterCache.withLock {
            ManagedChapterCache.invalidate(cacheDir)
            AtomicImageFile.write(getImage(book, src), input)
        }
    }

    @Synchronized
    fun isImageExist(book: Book, src: String): Boolean {
        return resolveImage(book, src) != null
    }

    fun getImageSuffix(src: String): String {
        if (io.legado.app.model.NativeReviewCard.isNativeSource(src)) return "png"
        return UrlUtil.getSuffix(src, "jpg")
    }

    /**
     * 打开 EPUB 压缩包。content URI 先复制为可随机访问的本地文件，必要时按修改时间更新。
     * 返回的 ZipFile 由调用方关闭。
     */
    @Throws(IOException::class, FileNotFoundException::class)
    fun getEpubFile(book: Book): ZipFile {
        val uri = book.getLocalUri()
        if (uri.isContentScheme()) {
            FileUtils.createFolderIfNotExist(downloadDir, cacheEpubFolderName)
            val path = FileUtils.getPath(downloadDir, cacheEpubFolderName, book.originName)
            val file = File(path)
            val doc = DocumentFile.fromSingleUri(appCtx, uri)
                ?: throw IOException("文件不存在")
            if (!file.exists() || doc.lastModified() > book.latestChapterTime) {
                LocalBook.getBookInputStream(book).use { inputStream ->
                    FileOutputStream(file).use { outputStream ->
                        inputStream.copyTo(outputStream)
                    }
                }
            }
            return ZipFile(file)
        }
        return ZipFile(uri.path)
    }

    /**
     * 以只读方式打开本地书籍；content URI 交给 ContentResolver，文件路径直接打开。
     *
     * @param book 需能定位到本地文件的书籍
     * @return 文件描述符，由调用方关闭；提供者未返回描述符时可能为 null
     */
    @Throws(IOException::class, FileNotFoundException::class)
    fun getBookPFD(book: Book): ParcelFileDescriptor? {
        val uri = book.getLocalUri()
        return if (uri.isContentScheme()) {
            appCtx.contentResolver.openFileDescriptor(uri, "r")
        } else {
            ParcelFileDescriptor.open(File(uri.path!!), ParcelFileDescriptor.MODE_READ_ONLY)
        }
    }

    /**
     * 返回缓存条目名及当前章节的逻辑别名，供目录标记和全文搜索批量判断。
     * 章节表和清单在文件门外取得，门内只校验一次托管条目；本地 TXT 返回空集合。
     */
    fun getChapterFiles(book: Book): HashSet<String> {
        if (book.isLocalTxt) return hashSetOf()
        val cacheDir = getCacheDir(book)
        if (book.isAudio || book.isVideo) return logicalCacheNames(cacheDir)
        val chapters = appDb.bookChapterDao.getChapterList(book.bookUrl).map { it.copy() }
        val manifest = CacheManifestHelper.read(book)
        return ManagedChapterCache.withLock {
            val names = hashSetOf<String>()
            cacheDir.list()?.filterNot { it == ManagedChapterCache.DIRECTORY_NAME }
                ?.let { names.addAll(it) }
            val entries = ManagedChapterCache.entries(cacheDir, ManagedChapterCache.Kind.TEXT)
            val byName = entries.associateBy { it.logicalName }
            val byUrl = entries.filter { it.metadata.chapterUrl.isNotEmpty() }
                .groupBy { it.metadata.chapterUrl }
            entries.forEach { entry ->
                names += entry.logicalName
                if (entry.nrPresent) names += entry.logicalName.removeSuffix(".nb") + ".nr"
            }
            chapters.filterNot { it.isVolume }.forEach { chapter ->
                val current = chapter.getFileName()
                val candidates = (listOf(current) +
                    CacheManifestHelper.historicalTextNames(manifest, chapter)).distinct()
                // 传统存在对象始终优先，包括空文件、目录和随后读取会报错的目标。
                val legacy = candidates.firstOrNull { File(cacheDir, it).exists() }
                val entry = if (legacy == null) candidates.asSequence().mapNotNull { byName[it] }
                    .firstOrNull { it.metadata.chapterUrl.isEmpty() || it.metadata.chapterUrl == chapter.url }
                    ?: byUrl[chapter.url]?.firstOrNull() else null
                if (legacy != null || entry != null) {
                    names += current
                    val nrPresent = if (legacy != null) {
                        File(cacheDir, legacy.removeSuffix(".nb") + ".nr").exists()
                    } else entry!!.nrPresent
                    if (nrPresent) names += chapter.getFileName("nr")
                }
            }
            names
        }
    }

    /**
     * 返回传统顶层文件与已提交托管正文的逻辑名；隐藏协议目录和未提交条目不暴露给调用方。
     * 图片目录仍保留为一个顶层条目，兼容旧的缓存管理调用。
     */
    private fun logicalCacheNames(cacheDir: File): HashSet<String> = ManagedChapterCache.withLock {
        val names = hashSetOf<String>()
        cacheDir.list()?.forEach { name ->
            if (name != ManagedChapterCache.DIRECTORY_NAME) names += name
        }
        ManagedChapterCache.entries(cacheDir, ManagedChapterCache.Kind.TEXT)
            .forEach { names += it.logicalName }
        names
    }

    /**
     * 批量获取指定书籍的缓存文件
     * 只扫描指定的文件夹列表，避免扫描整个book_cache目录
     * 用于优化离线缓存界面的加载速度
     * @param folderNames 需要扫描的文件夹名列表
     * @return Map<文件夹名, 文件列表>
     */
    fun getCacheFiles(folderNames: Set<String>): Map<String, HashSet<String>> {
        val result = mutableMapOf<String, HashSet<String>>()
        if (folderNames.isEmpty()) return result
        
        val cacheDir = File(downloadDir, cacheFolderName)
        if (!cacheDir.exists() || !cacheDir.isDirectory) {
            return result
        }
        
        folderNames.forEach { folderName ->
            val bookFolder = File(cacheDir, folderName)
            if (bookFolder.exists() && bookFolder.isDirectory) {
                result[folderName] = logicalCacheNames(bookFolder)
            }
        }
        return result
    }

    /**
     * 判断章节是否可按缓存或本地方式使用。
     * 音视频检查媒体缓存；本地 TXT 和无独立正文的卷标题直接视为可用。
     * 其他章节检查当前文件名及清单记录的历史文件名。
     */
    fun hasContent(book: Book, bookChapter: BookChapter): Boolean {
        if (book.isVideo || book.isAudio) {
            // 音视频章节的离线内容是媒体文件：判定要走"缓存时用的那个地址"，
            // 章节表里的地址可能已过期或被新解析结果覆盖，只看它会误判成没缓存
            return CacheManifestHelper.cachedMediaUrl(book, bookChapter) != null
        }
        if (book.isLocalTxt ||
            (bookChapter.isVolume && bookChapter.url.startsWith(bookChapter.title))
        ) return true
        val manifest = CacheManifestHelper.read(book)
        return ManagedChapterCache.withLock {
            BookCacheSnapshot.resolveText(
                getCacheDir(book),
                bookChapter.getFileName(),
                bookChapter.url,
                CacheManifestHelper.historicalTextNames(manifest, bookChapter),
            )?.file?.usableChapter() == true
        }
    }

    /**
     * 检测图片是否下载
     */
    fun hasImageContent(book: Book, bookChapter: BookChapter): Boolean {
        if (!hasContent(book, bookChapter)) return false
        return imagesReady(book, getContent(book, bookChapter))
    }

    internal fun imagesReady(book: Book, content: String?): Boolean {
        var ret = true
        val op = BitmapFactory.Options()
        op.inJustDecodeBounds = true
        content?.let {
            val matcher = AppPattern.imgPattern.matcher(it)
            while (matcher.find()) {
                val src = matcher.group(1)!!

                if (io.legado.app.model.NativeReviewCard.isNativeSource(src)) continue
                // 跳过 dp 和 bubble 协议
                if (src.startsWith("dp:", ignoreCase = true) || src.startsWith("bubble:", ignoreCase = true)) {
                    continue
                }

                val image = resolveImage(book, src)
                if (image == null) {
                    ret = false
                    continue
                }
                BitmapFactory.decodeFile(image.absolutePath, op)
                if (op.outWidth < 1 && op.outHeight < 1) {
                    if (SvgUtils.getSize(image.absolutePath) != null) {
                        continue
                    }
                    ret = false
                    deleteImageCache(book, getImage(book, src).name)
                }
            }
        }
        return ret
    }

    private fun checkImage(bytes: ByteArray): Boolean {
        val op = BitmapFactory.Options()
        op.inJustDecodeBounds = true
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, op)
        if (op.outWidth < 1 || op.outHeight < 1) {
            return ByteArrayInputStream(bytes).use { SvgUtils.getSize(it) }
                ?.let { it.width > 0 && it.height > 0 } == true
        }
        return true
    }

    private fun checkImage(file: File): Boolean {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, options)
        if (options.outWidth > 0 && options.outHeight > 0) return true
        return file.inputStream().use { SvgUtils.getSize(it) }
            ?.let { it.width > 0 && it.height > 0 } == true
    }

    /**
     * 优先读取当前或清单记录的正文缓存；已存在但为空的缓存返回 null。
     * 无缓存时尝试本地书籍读取，并将读取到的 EPUB 正文写入缓存；在线书不在此请求网络。
     */
    fun getContent(book: Book, bookChapter: BookChapter): String? {
        val manifest = CacheManifestHelper.read(book)
        val cached = ManagedChapterCache.withLock {
            BookCacheSnapshot.resolveText(
                getCacheDir(book), bookChapter.getFileName(), bookChapter.url,
                CacheManifestHelper.historicalTextNames(manifest, bookChapter),
            )?.let { it.file.readText() }
        }
        // 空传统正文仍阻断托管回退；不存在才尝试本地书籍读取。
        if (cached != null) return cached.takeIf { it.isNotEmpty() }
        if (book.isLocal) {
            val string = LocalBook.getContent(book, bookChapter)
            if (string != null && book.isEpub) {
                saveText(book, bookChapter, string)
            }
            return string
        }
        return null
    }

    /**
     * 删除章节内容
     */
    fun delContent(book: Book, bookChapter: BookChapter) {
        val cacheDir = getCacheDir(book)
        ManagedChapterCache.withLock {
            val manifest = CacheManifestHelper.read(book)
            val historicalNames = manifest?.chapters.orEmpty()
                .filter { it.url == bookChapter.url }
                .map { CacheManifestHelper.toChapter(it, book.bookUrl).getFileName() }
            try {
                ManagedChapterCache.deleteChapter(
                    cacheDir, (historicalNames + bookChapter.getFileName()).toSet(), bookChapter.url
                )
            } finally {
                CacheManifestHelper.invalidateCacheDir(cacheDir)
            }
        }
        //删掉缓存后清单里的"已缓存"要与实际一致
        CacheManifestHelper.refreshAsync(book)
    }

    /**
     * 设置单章是否去除正文开头的重复标题。
     * removeSameTitle 为 true 时删除 nr 标记；为 false 时创建标记。
     */
    fun setRemoveSameTitle(book: Book, bookChapter: BookChapter, removeSameTitle: Boolean) {
        val manifest = CacheManifestHelper.read(book)
        val cacheDir = getCacheDir(book)
        ManagedChapterCache.withLock {
            ManagedChapterCache.invalidate(cacheDir)
            val selected = BookCacheSnapshot.resolveText(
                cacheDir, bookChapter.getFileName(), bookChapter.url,
                CacheManifestHelper.historicalTextNames(manifest, bookChapter),
            )
            if (selected?.metadata != null) {
                ManagedChapterCache.setRemoveSameTitle(
                    cacheDir, selected.logicalName, removeSameTitle, bookChapter.url
                )
            } else {
                val marker = File(cacheDir,
                    (selected?.logicalName ?: bookChapter.getFileName()).removeSuffix(".nb") + ".nr")
                if (removeSameTitle) {
                    if (marker.exists() && !marker.delete()) throw IOException("无法删除章节标记: $marker")
                } else {
                    marker.createFileIfNotExist()
                    if (!marker.isFile) throw IOException("章节标记不是文件: $marker")
                }
            }
        }
        ContentProcessor.notifyLegacyMarker(book, bookChapter.getFileName("nr"), removeSameTitle)
    }

    /**
     * 获取是否去除重复标题
     */
    fun removeSameTitle(book: Book, bookChapter: BookChapter): Boolean {
        val manifest = CacheManifestHelper.read(book)
        val cacheDir = getCacheDir(book)
        return ManagedChapterCache.withLock {
            val selected = BookCacheSnapshot.resolveText(
                cacheDir, bookChapter.getFileName(), bookChapter.url,
                CacheManifestHelper.historicalTextNames(manifest, bookChapter),
            )
            if (selected?.metadata != null) {
                !selected.nrPresent
            } else {
                val name = selected?.logicalName ?: bookChapter.getFileName()
                !File(cacheDir, name.removeSuffix(".nb") + ".nr").exists()
            }
        }
    }

    /**
     * 格式化书名
     */
    fun formatBookName(name: String): String {
        return name
            .replace(AppPattern.nameRegex, "")
            .trim { it <= ' ' }
    }

    /**
     * 格式化作者
     */
    fun formatBookAuthor(author: String): String {
        return author
            .replace(AppPattern.authorRegex, "")
            .trim { it <= ' ' }
    }

    /**
     * 在换源或目录更新后，按旧标题寻找新目录中的阅读位置。
     * 取旧索引与比例估计位置覆盖的区间，再向两端各扩展 10 章，先比较净标题，再回退到章节号。
     * 旧索引非正时直接返回 0；其余情况下空新目录保留旧索引，匹配不足则将旧索引限制到新目录范围。
     * 结果是列表位置，而非章节实体的 index。
     */
    fun getDurChapter(
        oldDurChapterIndex: Int,
        oldDurChapterName: String?,
        newChapterList: List<BookChapter>,
        oldChapterListSize: Int = 0
    ): Int {
        if (oldDurChapterIndex <= 0) return 0
        if (newChapterList.isEmpty()) return oldDurChapterIndex
        val oldChapterNum = ChapterTitleMatcher.chapterNum(oldDurChapterName)
        val oldName = ChapterTitleMatcher.pureName(oldDurChapterName)
        val newChapterSize = newChapterList.size
        val durIndex =
            if (oldChapterListSize == 0) oldDurChapterIndex
            else oldDurChapterIndex * oldChapterListSize / newChapterSize
        val min = max(0, min(oldDurChapterIndex, durIndex) - 10)
        val max = min(newChapterSize - 1, max(oldDurChapterIndex, durIndex) + 10)
        var nameSim = 0.0
        var newIndex = 0
        var newNum = 0
        if (oldName.isNotEmpty()) {
            for (i in min..max) {
                val temp = ChapterTitleMatcher.similarity(oldDurChapterName, newChapterList[i].title)
                if (temp > nameSim) {
                    nameSim = temp
                    newIndex = i
                }
            }
        }
        if (nameSim < 0.96 && oldChapterNum > 0) {
            for (i in min..max) {
                val temp = ChapterTitleMatcher.chapterNum(newChapterList[i].title)
                if (temp == oldChapterNum) {
                    newNum = temp
                    newIndex = i
                    break
                } else if (abs(temp - oldChapterNum) < abs(newNum - oldChapterNum)) {
                    newNum = temp
                    newIndex = i
                }
            }
        }
        return if (nameSim > 0.96 || abs(newNum - oldChapterNum) < 1) {
            newIndex
        } else {
            min(max(0, newChapterList.size - 1), oldDurChapterIndex)
        }
    }

    fun getDurChapter(
        oldBook: Book,
        newChapterList: List<BookChapter>
    ): Int {
        return oldBook.run {
            getDurChapter(durChapterIndex, durChapterTitle, newChapterList, totalChapterNum)
        }
    }

}
