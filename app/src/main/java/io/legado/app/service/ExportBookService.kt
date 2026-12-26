package io.legado.app.service

import android.annotation.SuppressLint
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.lifecycle.lifecycleScope
import com.bumptech.glide.Glide
import io.legado.app.R
import io.legado.app.base.BaseService
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.constant.EventBus
import io.legado.app.constant.IntentAction
import io.legado.app.constant.NotificationId
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.AppWebDav
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.book.getExportFileName
import io.legado.app.help.book.isLocalModified
import io.legado.app.help.config.AppConfig
import io.legado.app.model.ImageProvider
import io.legado.app.model.NativeReviewCard
import io.legado.app.model.ReadBook
import io.legado.app.model.localBook.LocalBook
import io.legado.app.ui.book.cache.CacheActivity
import io.legado.app.utils.FileDoc
import io.legado.app.utils.FileUtils
import io.legado.app.utils.HtmlFormatter
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.activityPendingIntent
import io.legado.app.utils.cnCompare
import io.legado.app.utils.createFileIfNotExist
import io.legado.app.utils.find
import io.legado.app.utils.list
import io.legado.app.utils.mapAsync
import io.legado.app.utils.mapAsyncIndexed
import io.legado.app.utils.toSafeFileName
import io.legado.app.utils.openInputStream
import io.legado.app.utils.openOutputStream
import io.legado.app.utils.postEvent
import io.legado.app.utils.servicePendingIntent
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.writeFile
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectIndexed
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import me.ag2s.epublib.domain.Author
import me.ag2s.epublib.domain.Date
import me.ag2s.epublib.domain.EpubBook
import me.ag2s.epublib.domain.FileResourceProvider
import me.ag2s.epublib.domain.LazyResource
import me.ag2s.epublib.domain.LazyResourceProvider
import me.ag2s.epublib.domain.Metadata
import me.ag2s.epublib.domain.Resource
import me.ag2s.epublib.domain.TOCReference
import me.ag2s.epublib.epub.EpubWriter
import me.ag2s.epublib.epub.EpubWriterProcessor
import me.ag2s.epublib.util.ResourceUtil
import splitties.init.appCtx
import splitties.systemservices.notificationManager
import java.nio.charset.Charset
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min

/**
 * 导出书籍服务
 */
class ExportBookService : BaseService() {

    companion object {
        private const val RETRY_UPLOAD = "retryExportUpload"
        val exportProgress = ConcurrentHashMap<String, Int>()
        val exportMsg = ConcurrentHashMap<String, String>()
    }

    data class ExportConfig(
        val path: String,
        val type: String,
        val epubSize: Int = 1,
        val epubScope: String? = null,
    )

    private val groupKey = "${appCtx.packageName}.exportBook"
    private val waitExportBooks = linkedMapOf<String, ExportConfig>()
    private val failedUploads = linkedMapOf<String, android.net.Uri>()
    private var failedBooks = 0
    private var exportJob: Job? = null
    private var notificationContentText = appCtx.getString(R.string.service_starting)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            IntentAction.start -> kotlin.runCatching {
                val bookUrl = intent.getStringExtra("bookUrl")!!
                if (!exportProgress.contains(bookUrl)) {
                    val exportConfig = ExportConfig(
                        path = intent.getStringExtra("exportPath")!!,
                        type = intent.getStringExtra("exportType")!!,
                        epubSize = intent.getIntExtra("epubSize", 1),
                        epubScope = intent.getStringExtra("epubScope"),
                    )
                    waitExportBooks[bookUrl] = exportConfig
                    exportMsg[bookUrl] = getString(R.string.export_wait)
                    postEvent(EventBus.EXPORT_BOOK, bookUrl)
                    export()
                }
            }.onFailure {
                toastOnUi(it.localizedMessage)
            }

            RETRY_UPLOAD -> {
                if (exportJob?.isActive != true) {
                    val names = intent.getStringArrayExtra("names").orEmpty()
                    val uris = intent.getStringArrayExtra("uris").orEmpty()
                    names.zip(uris).forEach { (name, uri) -> failedUploads[name] = android.net.Uri.parse(uri) }
                    export(retry = true)
                }
            }

            IntentAction.stop -> {
                notificationManager.cancel(NotificationId.ExportBook)
                stopSelf()
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onDestroy() {
        super.onDestroy()
        exportProgress.clear()
        exportMsg.clear()
        waitExportBooks.keys.forEach {
            postEvent(EventBus.EXPORT_BOOK, it)
        }
    }

    @SuppressLint("MissingPermission")
    override fun startForegroundNotification() {
        val notification = NotificationCompat.Builder(this, AppConst.channelIdDownload)
            .setSmallIcon(R.drawable.ic_export)
            .setSubText(getString(R.string.export_book))
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setGroup(groupKey)
            .setGroupSummary(true)
        startForeground(NotificationId.ExportBookService, notification.build())
    }

    private fun upExportNotification(finish: Boolean = false) {
        val notification = NotificationCompat.Builder(this, AppConst.channelIdDownload)
            .setSmallIcon(R.drawable.ic_export)
            .setSubText(getString(R.string.export_book))
            .setContentIntent(activityPendingIntent<CacheActivity>("cacheActivity"))
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentText(notificationContentText)
            .setDeleteIntent(servicePendingIntent<ExportBookService>(IntentAction.stop))
            .setGroup(groupKey)
            .setOnlyAlertOnce(true)
        if (finish && failedUploads.isNotEmpty()) {
            notification.addAction(R.drawable.ic_export, getString(R.string.retry),
                servicePendingIntent<ExportBookService>(RETRY_UPLOAD) {
                    putExtra("names", failedUploads.keys.toTypedArray())
                    putExtra("uris", failedUploads.values.map { it.toString() }.toTypedArray())
                })
        }
        if (!finish) {
            notification.setOngoing(true)
            notification.addAction(
                R.drawable.ic_stop_black_24dp,
                getString(R.string.cancel),
                servicePendingIntent<ExportBookService>(IntentAction.stop),
            )
        }
        notificationManager.notify(NotificationId.ExportBook, notification.build())
    }

    private suspend fun upload(name: String, uri: android.net.Uri) {
        try {
            AppWebDav.exportWebDav(uri, name)
            failedUploads.remove(name)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            failedUploads[name] = uri
            AppLog.put("本地已导出，WebDAV 上传失败 $name", error)
        }
    }

    private fun export(retry: Boolean = false) {
        if (exportJob?.isActive == true) {
            return
        }
        exportJob = lifecycleScope.launch(IO) {
            if (retry) failedUploads.toMap().forEach { (name, uri) -> upload(name, uri) }
            while (isActive) {
                val (bookUrl, exportConfig) = waitExportBooks.entries.firstOrNull() ?: let {
                    notificationContentText = buildString {
                        append(if (failedBooks == 0) "本地导出完成" else "本地导出失败 $failedBooks 本")
                        if (failedUploads.isNotEmpty()) append("，WebDAV 未上传 ${failedUploads.size} 个文件")
                    }
                    upExportNotification(true)
                    stopSelf()
                    return@launch
                }
                exportProgress[bookUrl] = 0
                waitExportBooks.remove(bookUrl)
                var label = bookUrl
                val failuresBefore = failedUploads.size
                try {
                    val loadedBook = appDb.bookDao.getBook(bookUrl)
                        ?: throw NoStackTraceException("获取${bookUrl}书籍出错")
                    val book = refreshChapterList(loadedBook)
                    label = book.name
                    AppLog.put("📤开始导出《${book.name}》")
                    notificationContentText = getString(
                        R.string.export_book_notification_content,
                        book.name,
                        waitExportBooks.size,
                    )
                    upExportNotification()
                    if (exportConfig.type == "epub") {
                        if (exportConfig.epubScope.isNullOrBlank()) {
                            exportEpub(exportConfig.path, book)
                        } else {
                            CustomExporter(
                                exportConfig.epubScope,
                                exportConfig.epubSize,
                            ).export(exportConfig.path, book)
                        }
                    } else {
                        exportTxt(exportConfig.path, book)
                    }
                    val result = if (failedUploads.size > failuresBefore) "本地已导出，WebDAV 上传未完成"
                        else getString(R.string.export_success)
                    AppLog.put("《${book.name}》$result")
                    exportMsg[bookUrl] = result
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (e: Throwable) {
                    ensureActive()
                    failedBooks++
                    exportMsg[bookUrl] = e.localizedMessage ?: "ERROR"
                    AppLog.put("❌导出书籍<$label>出错", e)
                } finally {
                    exportProgress.remove(bookUrl)
                    postEvent(EventBus.EXPORT_BOOK, bookUrl)
                }
            }
        }
    }

    private fun refreshChapterList(book: Book): Book {
        if (!book.isLocalModified()) {
            return chapterRefreshResult(book, null)
        }
        val previous = appDb.bookDao.getBook(book.bookUrl)
            ?: throw NoStackTraceException("书籍已删除，无法刷新本地目录")
        val parsed = previous.copy(readConfig = previous.readConfig?.copy()).also {
            it.tocHtml = book.tocHtml
            it.infoHtml = book.infoHtml
        }
        val chapters = LocalBook.getChapterList(parsed)
        check(chapters.isNotEmpty()) { "本地目录为空" }
        parsed.totalChapterNum = chapters.size
        check(appDb.bookChapterDao.refreshForBook(parsed, chapters, previous = previous)) {
            "书籍已删除或目录已更新，无法刷新本地目录"
        }
        ReadBook.onChapterListUpdated(parsed)
        return chapterRefreshResult(book, parsed)
    }

    private data class SrcData(
        val chapterTitle: String,
        val chapterIndex: Int,
        val imageIndex: Int,
        val src: String,
    )

    private suspend fun exportTxt(path: String, book: Book) {
        exportMsg.remove(book.bookUrl)
        postEvent(EventBus.EXPORT_BOOK, book.bookUrl)
        val fileDoc = FileDoc.fromDir(path)
        exportTxt(fileDoc, book)
    }

    private suspend fun exportTxt(fileDoc: FileDoc, book: Book) {
        val filename = book.getExportFileName("txt")

        val charset = Charset.forName(AppConfig.exportCharset)
        // 图片按「书名_作者/images/章节序号_章节名」分目录存放，这些名字同样来自书名/章节标题，
        // 含 `/`、`\`、`*`、`|` 时会在导出目录里多出层级甚至创建失败，统一换成全角同形字符；
        // 章节目录再加序号前缀：标题为空、重名或顺序变动时都不会互相覆盖，排序也与目录一致
        val imageBookDir = "${book.name}_${book.author}".toSafeFileName().ifBlank { "book" }
        val bookDoc = fileDoc.publishExport(filename) { output ->
            output.openOutputStream().getOrThrow().bufferedWriter(charset).use { bw ->
                getAllContents(book) { text, srcList ->
                    var exportText = text
                    val nativeFiles = HashMap<String, java.io.File>()
                    srcList?.filter { NativeReviewCard.isNativeSource(it.src) }?.forEach { image ->
                        val rendered = runCatching { ImageProvider.cacheImage(book, image.src, null) }
                        rendered.onSuccess { nativeFiles[image.src] = it }
                        if (rendered.isFailure) {
                            val matcher = AppPattern.imgPattern.matcher(exportText)
                            while (matcher.find()) {
                                if (matcher.group(1) == image.src) {
                                    exportText = exportText.replace(
                                        matcher.group(), NativeReviewCard.fallbackText(image.src) ?: "[原生评论数据损坏]"
                                    )
                                    break
                                }
                            }
                        }
                    }
                    if (srcList == null) {
                        val matcher = AppPattern.imgPattern.matcher(exportText)
                        val nativeTags = mutableListOf<Pair<String, String>>()
                        while (matcher.find()) {
                            val src = matcher.group(1) ?: continue
                            if (NativeReviewCard.isNativeSource(src)) {
                                nativeTags.add(matcher.group() to src)
                            }
                        }
                        nativeTags.forEach { (tag, src) ->
                            exportText = exportText.replace(tag, NativeReviewCard.fallbackText(src) ?: "[原生评论数据损坏]")
                        }
                    }
                    bw.write(exportText)
                    srcList?.forEach {
                        val nativeCard = NativeReviewCard.isNativeSource(it.src)
                        val vFile = if (nativeCard) {
                            nativeFiles[it.src]
                        } else {
                            BookHelp.getImage(book, it.src)
                        }
                        if (vFile?.exists() == true) {
                            val suffix = if (nativeCard) "png" else "jpg"
                            fileDoc.createFileIfNotExist(
                                "${it.imageIndex}-${MD5Utils.md5Encode16(it.src)}.$suffix",
                                subDirs = arrayOf(
                                    imageBookDir,
                                    "images",
                                    // chapter.index 是 0 起的排序序号，目录前缀按人读的 1 起编号
                                    it.chapterTitle.toImageChapterDir(it.chapterIndex + 1),
                                ),
                            ).writeFile(vFile)
                        }
                    }
                }
            }
        }
        if (AppConfig.exportToWebDav) {
            // 导出到webdav
            upload(filename, bookDoc.uri)
        }
    }

    private suspend fun getAllContents(
        book: Book,
        append: suspend (text: String, srcList: ArrayList<SrcData>?) -> Unit,
    ) = coroutineScope {
        val useReplace = AppConfig.exportUseReplace && book.getUseReplaceRule()
        val contentProcessor = ContentProcessor.get(book.name, book.origin)
        val qy = "${book.name}\n${
            getString(R.string.author_show, book.getRealAuthor())
        }\n${
            getString(
                R.string.intro_show,
                "\n" + HtmlFormatter.format(book.getDisplayIntro()),
            )
        }"
        append(qy, null)
        val threads = if (AppConfig.parallelExportBook) {
            AppConst.MAX_THREAD
        } else {
            1
        }
        flow {
            appDb.bookChapterDao.getChapterList(book.bookUrl).forEach { chapter ->
                emit(chapter)
            }
        }.mapAsync(threads) { chapter ->
            getExportData(book, chapter, contentProcessor, useReplace)
        }.collectIndexed { index, result ->
            postEvent(EventBus.EXPORT_BOOK, book.bookUrl)
            exportProgress[book.bookUrl] = index
            append.invoke(result.first, result.second)
        }
    }

    private suspend fun getExportData(
        book: Book,
        chapter: BookChapter,
        contentProcessor: ContentProcessor,
        useReplace: Boolean,
    ): Pair<String, ArrayList<SrcData>?> {
        val content = BookHelp.getContent(book, chapter)
        val content1 = contentProcessor
            .getContent(
                book,
                // 不导出vip标识
                chapter.apply { isVip = false },
                content ?: if (chapter.isVolume) "" else "null",
                includeTitle = !AppConfig.exportNoChapterName,
                useReplace = useReplace,
                chineseConvert = false,
                reSegment = false,
            ).toString()
        if (AppConfig.exportPictureFile) {
            // txt导出图片文件
            val srcList = arrayListOf<SrcData>()
            content?.split("\n")?.forEachIndexed { index, text ->
                val matcher = AppPattern.imgPattern.matcher(text)
                while (matcher.find()) {
                    matcher.group(1)?.let {
                        val src = NetworkUtils.getAbsoluteURL(chapter.url, it)
                        // imageIndex 取图片所在行号，仅用于同章内命名；目录归属用的是 chapterIndex，
                        // 不能混用，否则每张图都会生成一个独立的章节目录
                        srcList.add(SrcData(chapter.title, chapter.index, index, src))
                    }
                }
            }
            return Pair("\n\n$content1", srcList)
        } else {
            return Pair("\n\n$content1", null)
        }
    }

    /**
     * 导出Epub
     */
    private suspend fun exportEpub(path: String, book: Book) {
        exportMsg.remove(book.bookUrl)
        postEvent(EventBus.EXPORT_BOOK, book.bookUrl)
        val fileDoc = FileDoc.fromDir(path)
        exportEpub(fileDoc, book)
    }

    private suspend fun exportEpub(fileDoc: FileDoc, book: Book) {
        val filename = book.getExportFileName("epub")

        val epubBook = EpubBook()
        epubBook.version = "2.0"
        // 设置元数据
        setEpubMetadata(book, epubBook)
        // 设置封面
        setCover(book, epubBook)
        // 设置样式及正文模板等资源
        val contentModel = setAssets(fileDoc, book, epubBook)

        // 设置正文
        setEpubContent(contentModel, book, epubBook)

        val bookDoc = fileDoc.publishExport(filename) { output ->
            val exportContext = currentCoroutineContext()
            EpubExportResources.write(
                epubBook,
                openOutput = { output.openOutputStream().getOrThrow() },
                deleteOutput = { true },
                checkActive = { exportContext.ensureActive() },
            )
        }

        if (AppConfig.exportToWebDav) {
            // 导出到webdav
            upload(filename, bookDoc.uri)
        }
    }

    private fun setAssets(doc: FileDoc, book: Book, epubBook: EpubBook): String {
        val customPath = doc.find("Asset")
        val contentModel = if (customPath == null) { // 使用内置模板
            setAssets(book, epubBook)
        } else { // 外部模板
            setAssetsExternal(customPath, book, epubBook)
        }

        return contentModel
    }

    private fun setAssetsExternal(doc: FileDoc, book: Book, epubBook: EpubBook): String {
        var contentModel = ""
        doc.list()!!.forEach { folder ->
            if (folder.isDir && folder.name == "Text") {
                folder.list()!!.sortedWith { o1, o2 ->
                    o1.name.cnCompare(o2.name)
                }.forEach loop@{ file ->
                    if (file.isDir) {
                        return@loop
                    }
                    when {
                        // 正文模板
                        file.name.equals("chapter.html", true) ||
                            file.name.equals("chapter.xhtml", true) -> {
                            contentModel = file.readText()
                        }
                        // 封面等其他模板
                        file.name.endsWith("html", true) -> {
                            epubBook.addSection(
                                FileUtils.getNameExcludeExtension(file.name),
                                ResourceUtil.createPublicResource(
                                    book.name,
                                    book.getRealAuthor(),
                                    book.getDisplayIntro(),
                                    book.kind,
                                    book.wordCount,
                                    file.readText(),
                                    "${folder.name}/${file.name}",
                                ),
                            )
                        }
                        // 其他格式文件当做资源文件
                        else -> {
                            epubBook.resources.add(
                                EpubExportResources.lazyResource("${folder.name}/${file.name}") {
                                    file.openInputStream().getOrThrow()
                                },
                            )
                        }
                    }
                }
            } else if (folder.isDir) {
                // 资源文件
                folder.list()!!.forEach loop2@{
                    if (it.isDir) {
                        return@loop2
                    }
                    epubBook.resources.add(
                        EpubExportResources.lazyResource("${folder.name}/${it.name}") {
                            it.openInputStream().getOrThrow()
                        },
                    )
                }
            } else { // Asset下面的资源文件
                epubBook.resources.add(
                    EpubExportResources.lazyResource(folder.name) {
                        folder.openInputStream().getOrThrow()
                    },
                )
            }
        }
        return contentModel
    }

    private fun setAssets(book: Book, epubBook: EpubBook): String {
        epubBook.resources.add(
            Resource(
                appCtx.assets.open("epub/fonts.css").readBytes(),
                "Styles/fonts.css",
            ),
        )
        epubBook.resources.add(
            Resource(
                appCtx.assets.open("epub/main.css").readBytes(),
                "Styles/main.css",
            ),
        )
        epubBook.resources.add(
            Resource(
                appCtx.assets.open("epub/logo.png").readBytes(),
                "Images/logo.png",
            ),
        )
        epubBook.addSection(
            getString(R.string.img_cover),
            ResourceUtil.createPublicResource(
                book.name,
                book.getRealAuthor(),
                book.getDisplayIntro(),
                book.kind,
                book.wordCount,
                String(appCtx.assets.open("epub/cover.html").readBytes()),
                "Text/cover.html",
            ),
        )
        epubBook.addSection(
            getString(R.string.book_intro),
            ResourceUtil.createPublicResource(
                book.name,
                book.getRealAuthor(),
                book.getDisplayIntro(),
                book.kind,
                book.wordCount,
                String(appCtx.assets.open("epub/intro.html").readBytes()),
                "Text/intro.html",
            ),
        )
        return String(appCtx.assets.open("epub/chapter.html").readBytes())
    }

    private fun setCover(book: Book, epubBook: EpubBook) {
        kotlin.runCatching {
            val file = Glide.with(this)
                .asFile()
                .load(book.getDisplayCover())
                .submit()
                .get()
            val provider = LazyResourceProvider { _ ->
                file.inputStream()
            }
            epubBook.coverImage = LazyResource(provider, "Images/cover.jpg")
        }.onFailure {
            AppLog.put("获取书籍封面出错\n${it.localizedMessage}", it)
        }
    }

    private suspend fun setEpubContent(
        contentModel: String,
        book: Book,
        epubBook: EpubBook,
    ) = coroutineScope {
        // 正文
        val useReplace = AppConfig.exportUseReplace && book.getUseReplaceRule()
        val contentProcessor = ContentProcessor.get(book.name, book.origin)
        val replaceBook = book.toReplaceBook()
        val threads = if (AppConfig.parallelExportBook) {
            AppConst.MAX_THREAD
        } else {
            1
        }
        var parentSection: TOCReference? = null
        flow {
            appDb.bookChapterDao.getChapterList(book.bookUrl).forEach { chapter ->
                emit(chapter)
            }
        }.mapAsyncIndexed(threads) { index, chapter ->
            val content = BookHelp.getContent(book, chapter)
            val (contentFix, resources) = fixPic(
                book,
                content ?: if (chapter.isVolume) "" else "null",
                chapter,
            )
            // 不导出vip标识
            chapter.isVip = false
            val content1 = contentProcessor
                .getContent(
                    book,
                    chapter,
                    contentFix,
                    includeTitle = false,
                    useReplace = useReplace,
                    chineseConvert = false,
                    reSegment = false,
                    forceRemoveTitle = true,
                ).toString()
            val title = chapter.run {
                // 不导出vip标识
                isVip = false
                getDisplayTitle(
                    contentProcessor.getTitleReplaceRules(),
                    useReplace = useReplace,
                    replaceBook = replaceBook,
                )
            }
            val chapterResource = ResourceUtil.createChapterResource(
                title.replace("\uD83D\uDD12", ""),
                content1,
                contentModel,
                "Text/chapter_$index.html",
            )
            ExportChapter(title, chapterResource, resources, chapter)
        }.collectIndexed { index, exportChapter ->
            postEvent(EventBus.EXPORT_BOOK, book.bookUrl)
            exportProgress[book.bookUrl] = index
            val (title, chapterResource, resources, chapter) = exportChapter
            epubBook.resources.addAll(resources)
            if (chapter.isVolume) {
                parentSection = epubBook.addSection(title, chapterResource)
            } else if (parentSection == null) {
                epubBook.addSection(title, chapterResource)
            } else {
                epubBook.addSection(parentSection, title, chapterResource)
            }
        }
    }

    data class ExportChapter(
        val title: String,
        val chapterResource: Resource,
        val resources: ArrayList<Resource>,
        val chapter: BookChapter,
    )

    private suspend fun fixPic(
        book: Book,
        content: String,
        chapter: BookChapter,
    ): Pair<String, ArrayList<Resource>> {
        val data = StringBuilder("")
        val resources = arrayListOf<Resource>()
        content.split("\n").forEach { text ->
            var text1 = text
            val matcher = AppPattern.imgPattern.matcher(text)
            while (matcher.find()) {
                matcher.group(1)?.let {
                    val src = NetworkUtils.getAbsoluteURL(chapter.url, it)
                    val originalHref =
                        "${MD5Utils.md5Encode16(src)}.${BookHelp.getImageSuffix(src)}"
                    val href =
                        "Images/${MD5Utils.md5Encode16(src)}.${BookHelp.getImageSuffix(src)}"
                    val nativeCard = NativeReviewCard.isNativeSource(src)
                    val vFile = if (nativeCard) {
                        runCatching { ImageProvider.cacheImage(book, src, null) }.getOrNull()
                    } else {
                        BookHelp.getImage(book, src)
                    }
                    val fp = vFile?.let { FileResourceProvider(it.parent) }
                    if (vFile?.exists() == true && fp != null) {
                        val img = LazyResource(fp, href, originalHref)
                        resources.add(img)
                        if (nativeCard) {
                            text1 = text1.replace(matcher.group(), "<img src=\"../$href\"/>")
                        } else {
                            text1 = text1.replace(src, "../$href")
                        }
                    } else if (nativeCard) {
                        val fallback = NativeReviewCard.fallbackText(src) ?: "[原生评论数据损坏]"
                        text1 = text1.replace(matcher.group(), fallback.lineSequence()
                            .joinToString("<br/>") { android.text.TextUtils.htmlEncode(it) })
                    } else {
                        text1 = text1.replace(src, "../$href")
                    }
                }
            }
            data.append(text1).append("\n")
        }
        return data.toString() to resources
    }

    private fun setEpubMetadata(book: Book, epubBook: EpubBook) {
        val metadata = Metadata()
        metadata.titles.add(book.name) // 书籍的名称
        metadata.authors.add(Author(book.getRealAuthor())) // 书籍的作者
        metadata.language = "zh" // 数据的语言
        metadata.dates.add(Date()) // 数据的创建日期
        metadata.publishers.add("Legado") // 书籍的出版者
        metadata.descriptions.add(book.getDisplayIntro()) // 书籍的简介
        // metadata.subjects.add("")//书籍的主题，在静读天下里面有使用这个分类书籍
        epubBook.metadata = metadata
    }

    // ////EPUB 导出结束

    // ////自定义导出器开始
    /**
     * 自定义导出器
     * @param scopeStr 导出范围字符串
     * @param size epub 文件包含最大章节数
     */
    inner class CustomExporter(scopeStr: String, private val size: Int) {

        private var scope = parseScope(scopeStr)

        /**
         * 导出Epub
         * @param path 导出的路径
         * @param book 书籍
         */
        suspend fun export(
            path: String,
            book: Book,
        ) {
            exportProgress[book.bookUrl] = 0
            exportMsg.remove(book.bookUrl)
            postEvent(EventBus.EXPORT_BOOK, book.bookUrl)
            val currentTimeMillis = System.currentTimeMillis()
            val count = appDb.bookChapterDao.getChapterCount(book.bookUrl)
            scope = scope.filter { it < count }.toHashSet()

            val fileDoc = FileDoc.fromDir(path)

            val (contentModel, epubList) = createEpubs(book, fileDoc)
            var progressBar = 0.0
            epubList.forEachIndexed { index, ep ->
                val (filename, epubBook) = ep
                // 设置正文
                setEpubContent(
                    contentModel,
                    book,
                    epubBook,
                    index,
                ) { _, _ ->
                    // 将章节写入内存时更新进度条
                    postEvent(EventBus.EXPORT_BOOK, book.bookUrl)
                    progressBar += book.totalChapterNum.toDouble() / scope.size / 2
                    exportProgress[book.bookUrl] = progressBar.toInt()
                }
                save2Drive(filename, epubBook, fileDoc) { total, _ ->
                    // 写入硬盘时更新进度条
                    progressBar += book.totalChapterNum.toDouble() / epubList.size / total / 2
                    postEvent(EventBus.EXPORT_BOOK, book.bookUrl)
                    exportProgress[book.bookUrl] = progressBar.toInt()
                }
            }

            val elapsed = System.currentTimeMillis() - currentTimeMillis
            AppLog.put("分割导出书籍 ${book.name} 一共耗时 $elapsed")
        }

        /**
         * 设置epub正文
         *
         * @param contentModel 正文模板
         * @param book 书籍
         * @param epubBook 分割后的epub
         * @param epubBookIndex 分割后的epub序号
         */
        private suspend fun setEpubContent(
            contentModel: String,
            book: Book,
            epubBook: EpubBook,
            epubBookIndex: Int,
            updateProgress: (chapterList: MutableList<BookChapter>, index: Int) -> Unit,
        ) {
            // 正文
            val useReplace = AppConfig.exportUseReplace && book.getUseReplaceRule()
            val contentProcessor = ContentProcessor.get(book.name, book.origin)
            val replaceBook = book.toReplaceBook()
            var chapterList: MutableList<BookChapter> = ArrayList()
            appDb.bookChapterDao.getChapterList(book.bookUrl).forEachIndexed { index, chapter ->
                if (scope.contains(index)) {
                    chapterList.add(chapter)
                }
                if (scope.size == chapterList.size) {
                    return@forEachIndexed
                }
            }
            // val totalChapterNum = book.totalChapterNum / scope.size
            if (chapterList.isEmpty()) {
                throw RuntimeException("书籍<${book.name}>(${epubBookIndex + 1})未找到章节信息")
            }
            chapterList = chapterList.subList(
                epubBookIndex * size,
                min(scope.size, (epubBookIndex + 1) * size),
            )
            chapterList.forEachIndexed { index, chapter ->
                currentCoroutineContext().ensureActive()
                updateProgress(chapterList, index)
                BookHelp.getContent(book, chapter).let { content ->
                    val (contentFix, resources) = fixPic(
                        book,
                        content ?: if (chapter.isVolume) "" else "null",
                        chapter,
                    )
                    epubBook.resources.addAll(resources)
                    val content1 = contentProcessor
                        .getContent(
                            book,
                            chapter,
                            contentFix,
                            includeTitle = false,
                            useReplace = useReplace,
                            chineseConvert = false,
                            reSegment = false,
                            forceRemoveTitle = true,
                        ).toString()
                    val title = chapter.run {
                        // 不导出vip标识
                        isVip = false
                        getDisplayTitle(
                            contentProcessor.getTitleReplaceRules(),
                            useReplace = useReplace,
                            replaceBook = replaceBook,
                        )
                    }
                    epubBook.addSection(
                        title,
                        ResourceUtil.createChapterResource(
                            title.replace("\uD83D\uDD12", ""),
                            content1,
                            contentModel,
                            "Text/chapter_$index.html",
                        ),
                    )
                }
            }
        }

        /**
         * 创建多个epub 对象
         *
         * 分割epub时，一个书籍需要创建多个epub对象
         * @param book 书籍
         * @param fileDoc 导出文件夹文档
         *
         * @return 正文模板字符串与 EPUB 文件名、对象配对列表
         */
        private fun createEpubs(
            book: Book,
            fileDoc: FileDoc,
        ): Pair<String, List<Pair<String, EpubBook>>> {
            val paresNumOfEpub = paresNumOfEpub(scope.size, size)
            val result: MutableList<Pair<String, EpubBook>> = ArrayList(paresNumOfEpub)
            var contentModel = ""
            for (i in 1..paresNumOfEpub) {
                val filename = book.getExportFileName("epub", i)

                val epubBook = EpubBook()
                epubBook.version = "2.0"
                // 设置元数据
                setEpubMetadata(book, epubBook)
                // 设置封面
                setCover(book, epubBook)
                // 设置样式及正文模板等资源
                contentModel = setAssets(fileDoc, book, epubBook)

                // 添加 EPUB 对象
                result.add(Pair(filename, epubBook))
            }
            return Pair(contentModel, result)
        }

        /**
         * 保存文件到 设备
         */
        private suspend fun save2Drive(
            filename: String,
            epubBook: EpubBook,
            fileDoc: FileDoc,
            callback: (total: Int, progress: Int) -> Unit,
        ) {
            val bookDoc = fileDoc.publishExport(filename) { output ->
                val exportContext = currentCoroutineContext()
                EpubExportResources.write(
                    epubBook,
                    writer = EpubWriter().setCallback(object : EpubWriterProcessor.Callback {
                        override fun onProgressing(total: Int, progress: Int) {
                            callback(total, progress)
                        }
                    }),
                    openOutput = { output.openOutputStream().getOrThrow() },
                    deleteOutput = { true },
                    checkActive = { exportContext.ensureActive() },
                )
            }

            if (AppConfig.exportToWebDav) {
                // 导出到webdav
                upload(filename, bookDoc.uri)
            }
        }

        /**
         * 解析 分割epub后的数量
         *
         * @param total 章节总数
         * @param size 每个epub文件包含多少章节
         */
        private fun paresNumOfEpub(total: Int, size: Int): Int {
            val i = total % size
            var result = total / size
            if (i > 0) {
                result++
            }
            return result
        }

        /**
         * 解析范围字符串
         *
         * @param scope 范围字符串
         * @return 范围
         *
         * @since 2023/5/22
         * @author Discut
         */
        private fun parseScope(scope: String): Set<Int> {
            val split = scope.split(",")

            val result = linkedSetOf<Int>()
            for (s in split) {
                val v = s.split("-")
                if (v.size != 2) {
                    result.add(s.toInt() - 1)
                    continue
                }
                val left = v[0].toInt()
                val right = v[1].toInt()
                if (left > right) {
                    AppLog.put("Error expression : $s; left > right")
                    continue
                }
                for (i in left..right) {
                    result.add(i - 1)
                }
            }
            return result
        }
    }
}

internal fun chapterRefreshResult(original: Book, parsed: Book?): Book = parsed ?: original

/**
 * TXT 导出图片的章节目录名：「章节序号_安全标题」。
 *
 * 章节标题来自书源，可能含 `/`、`*`、`|` 等字符（会造出多出来的层级或直接创建失败），
 * 也可能被替换规则清空。统一走 [toSafeFileName] 换成全角同形字符，并加序号前缀保证
 * 目录唯一、排序与目录顺序一致。
 *
 * @param chapterNumber 从 1 开始的章节序号，与用户数章节的口径一致（`BookChapter.index` 是 0 起）。
 */
private fun String.toImageChapterDir(chapterNumber: Int): String {
    val title = toSafeFileName().trim()
    return if (title.isEmpty()) {
        "%05d".format(Locale.ROOT, chapterNumber)
    } else {
        "%05d_%s".format(Locale.ROOT, chapterNumber, title)
    }
}
