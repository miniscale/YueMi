package io.legado.app.api.controller

import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import androidx.core.graphics.drawable.toBitmap
import com.bumptech.glide.Glide
import io.legado.app.api.ReturnData
import io.legado.app.constant.EventBus
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookProgress
import io.legado.app.data.entities.BookSource
import io.legado.app.exception.NoBooksDirException
import io.legado.app.help.AppWebDav
import io.legado.app.help.CacheManager
import io.legado.app.help.book.BookDeletion
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.book.isLocal
import io.legado.app.help.config.AppConfig
import io.legado.app.help.glide.ImageLoader
import io.legado.app.model.BookCover
import io.legado.app.model.ImageProvider
import io.legado.app.model.ReadBook
import io.legado.app.model.WebBookshelfGroups
import io.legado.app.model.localBook.LocalBook
import io.legado.app.model.webBook.WebBook
import io.legado.app.utils.GSON
import io.legado.app.utils.cnCompare
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.postEvent
import io.legado.app.utils.printOnDebug
import io.legado.app.utils.stackTraceStr
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.runBlocking
import splitties.init.appCtx
import java.io.File
import java.util.WeakHashMap
import java.util.concurrent.TimeUnit

object BookController {

    private val defaultCoverCache by lazy { WeakHashMap<Drawable, Bitmap>() }

    /**
     * 书架所有书籍
     */
    val bookshelf: ReturnData
        get() {
            val books = appDb.bookDao.all
            val returnData = ReturnData()
            return if (books.isEmpty()) {
                returnData.setErrorMsg("还没有添加小说")
            } else {
                val data = when (AppConfig.bookshelfSort) {
                    1 -> books.sortedByDescending { it.latestChapterTime }
                    2 -> books.sortedWith { o1, o2 ->
                        o1.name.cnCompare(o2.name)
                    }

                    3 -> books.sortedBy { it.order }
                    else -> books.sortedByDescending { it.durChapterTime }
                }
                returnData.setData(data)
            }
        }

    /**
     * 获取手机书架当前可见分组及其书籍 URL，分组 ID 用字符串避免 JavaScript Long 精度丢失。
     */
    val bookshelfGroups: ReturnData
        get() {
            val returnData = ReturnData()
            val groups = appDb.bookGroupDao.all.map {
                WebBookshelfGroups.Group(it.groupId, it.groupName, it.order, it.show)
            }
            val books = appDb.bookDao.all.map {
                WebBookshelfGroups.Book(it.bookUrl, it.type, it.group)
            }
            val data = WebBookshelfGroups.select(groups, books)
            returnData.setData(data)
            return returnData
        }

    /**
     * 获取封面
     */
    fun getCover(parameters: Map<String, List<String>>): ReturnData {
        val returnData = ReturnData()
        val coverPath = parameters["path"]?.firstOrNull()
        val ftBitmap = ImageLoader.loadBitmap(appCtx, coverPath)
            .override(84, 112)
            .centerCrop()
            .submit()
        return try {
            returnData.setData(ftBitmap.get(3, TimeUnit.SECONDS))
        } catch (e: Exception) {
            try {
                val defaultBitmap = defaultCoverCache.getOrPut(BookCover.defaultDrawable) {
                    Glide.with(appCtx)
                        .asBitmap()
                        .load(BookCover.defaultDrawable.toBitmap())
                        .override(84, 112)
                        .centerCrop()
                        .submit()
                        .get()
                }
                returnData.setData(defaultBitmap)
            } catch (e: Exception) {
                returnData.setErrorMsg(e.localizedMessage ?: "getCover error")
            }
        }
    }

    /**
     * 获取正文图片
     */
    fun getImg(parameters: Map<String, List<String>>): ReturnData {
        val returnData = ReturnData()
        val bookUrl = parameters["url"]?.firstOrNull()
            ?: return returnData.setErrorMsg("bookUrl为空")
        val src = parameters["path"]?.firstOrNull()
            ?: return returnData.setErrorMsg("图片链接为空")
        val width = parameters["width"]?.firstOrNull()?.toIntOrNull() ?: 640
        if (width !in 1..8192 || src.length > io.legado.app.model.WebSvgImage.MAX_BYTES) {
            return returnData.setErrorMsg("图片参数超限")
        }
        // 每次请求都从数据库获取书籍，避免并发读取共用可变的书籍状态。
        val book = appDb.bookDao.getBook(bookUrl)
            ?: return returnData.setErrorMsg("bookUrl不对")
        val bookSource = appDb.bookSourceDao.getBookSource(book.origin)
        val bubble = when {
            src.startsWith("dp:", true) && AppConfig.dpProtocolEnabled ->
                io.legado.app.model.ParagraphBubbleSource.parse(src).renderSrc
            io.legado.app.model.ParagraphBubbleRenderer.isBubbleSrc(src) ->
                src.substringBefore(",{")
            else -> null
        }
        if (bubble != null) {
            return try {
                val svg = io.legado.app.model.ParagraphBubbleRenderer.renderSvg(bubble)
                returnData.setData(io.legado.app.model.WebSvgImage.Response(
                    io.legado.app.model.WebSvgImage.selfContained(svg) { null }
                ))
            } catch (_: Exception) {
                returnData.setErrorMsg("气泡SVG无效或超限")
            }
        }
        val bitmap = runBlocking {
            ImageProvider.cacheImage(book, src, bookSource)
            ImageProvider.getImage(book, src, width)
        }
        return returnData.setData(bitmap)
    }

    /**
     * 更新目录
     */
    fun refreshToc(parameters: Map<String, List<String>>): ReturnData {
        val returnData = ReturnData()
        try {
            val bookUrl = parameters["url"]?.firstOrNull()
            if (bookUrl.isNullOrEmpty()) {
                return returnData.setErrorMsg("参数url不能为空，请指定书籍地址")
            }
            val book = appDb.bookDao.getBook(bookUrl)
                ?: return returnData.setErrorMsg("未在数据库找到对应书籍，请先添加")
            val previous = book.copy(readConfig = book.readConfig?.copy())
            val parsed = book.copy(readConfig = book.readConfig?.copy()).also {
                it.tocHtml = book.tocHtml
                it.infoHtml = book.infoHtml
            }
            if (book.isLocal) {
                val toc = LocalBook.getChapterList(parsed)
                parsed.totalChapterNum = toc.size
                if (!appDb.bookChapterDao.refreshForBook(parsed, toc, previous = previous)) {
                    return returnData.setErrorMsg("书籍已删除或已变更，请重试")
                }
                return returnData.setData(toc)
            } else {
                val bookSource = appDb.bookSourceDao.getBookSource(book.origin)
                    ?: return returnData.setErrorMsg("未找到对应书源,请换源")
                val toc = runBlocking {
                    if (parsed.tocUrl.isBlank()) {
                        WebBook.getBookInfoAwait(bookSource, parsed)
                    }
                    WebBook.getChapterListAwait(bookSource, parsed).getOrThrow()
                }
                parsed.totalChapterNum = toc.size
                parsed.lastCheckTime = System.currentTimeMillis()
                toc.lastOrNull { !it.isVolume }?.title?.let { parsed.latestChapterTitle = it }
                if (!appDb.bookChapterDao.refreshForBook(parsed, toc, bookUrl, previous = previous)) {
                    return returnData.setErrorMsg("书籍已删除或已变更，请重试")
                }
                if (bookUrl != parsed.bookUrl) BookHelp.updateCacheFolder(previous, parsed)
                return returnData.setData(toc)
            }
        } catch (e: Exception) {
            return returnData.setErrorMsg(e.localizedMessage ?: "refresh toc error")
        }
    }

    /**
     * 获取目录
     */
    fun getChapterList(parameters: Map<String, List<String>>): ReturnData {
        val bookUrl = parameters["url"]?.firstOrNull()
        val returnData = ReturnData()
        if (bookUrl.isNullOrEmpty()) {
            return returnData.setErrorMsg("参数url不能为空，请指定书籍地址")
        }
        val chapterList = appDb.bookChapterDao.getChapterList(bookUrl)
        if (chapterList.isEmpty()) {
            return refreshToc(parameters)
        }
        return returnData.setData(chapterList)
    }

    /**
     * 获取正文
     */
    fun getBookContent(parameters: Map<String, List<String>>): ReturnData {
        val bookUrl = parameters["url"]?.firstOrNull()
        val index = parameters["index"]?.firstOrNull()?.toIntOrNull()
        val includeTitle = parameters["includeTitle"]?.firstOrNull() == "true"
        val returnData = ReturnData()
        if (bookUrl.isNullOrEmpty()) {
            return returnData.setErrorMsg("参数url不能为空，请指定书籍地址")
        }
        if (index == null) {
            return returnData.setErrorMsg("参数index不能为空, 请指定目录序号")
        }
        val (book, chapter) = runBlocking {
            awaitBookContentContext(
                findBook = { appDb.bookDao.getBook(bookUrl) },
                findChapter = { appDb.bookChapterDao.getChapter(bookUrl, index) },
            )
        } ?: return returnData.setErrorMsg("未找到")
        var content: String? = BookHelp.getContent(book, chapter)
        if (content != null) {
            val contentProcessor = ContentProcessor.get(book.name, book.origin)
            content = runBlocking {
                contentProcessor.getContent(book, chapter, content, includeTitle = includeTitle)
                    .toString()
            }
            return returnData.setData(webImageContent(content, if (includeTitle) chapter.imgUrl else null))
        }
        val bookSource = appDb.bookSourceDao.getBookSource(book.origin)
            ?: return returnData.setErrorMsg("未找到书源")
        try {
            content = runBlocking {
                WebBook.getContentAwait(bookSource, book, chapter).let {
                    val contentProcessor = ContentProcessor.get(book.name, book.origin)
                    contentProcessor.getContent(book, chapter, it, includeTitle = includeTitle)
                        .toString()
                }
            }
            returnData.setData(webImageContent(content, if (includeTitle) chapter.imgUrl else null))
        } catch (e: Exception) {
            returnData.setErrorMsg(e.stackTraceStr)
        }
        return returnData
    }

    private fun webImageContent(content: String, titleImage: String?): String {
        val loader = io.legado.app.model.WebSvgImageLoader()
        val scale = io.legado.app.help.config.BubblePackageManager.currentEntry().config.sizeScale
            .takeIf { it.isFinite() }?.coerceIn(0.5f, 1.5f) ?: 1f
        return try {
            val withTitleImage = io.legado.app.model.WebSvgImage.withTitleImage(content, titleImage)
            io.legado.app.model.WebSvgImage.transformContent(withTitleImage, scale, loader::fetch)
        } catch (_: Exception) {
            // 统一转换 SVG、解析和网络异常，避免错误信息泄露书源变量或私有地址。
            throw IllegalArgumentException("章节SVG无效或超限")
        }
    }

    /**
     * 保存书籍
     */
    suspend fun saveBook(postData: String?): ReturnData {
        val returnData = ReturnData()
        GSON.fromJsonObject<Book>(postData).getOrNull()?.let { book ->
            AppWebDav.uploadBookProgress(book)
            book.save()
            return returnData.setData("")
        }
        return returnData.setErrorMsg("格式不对")
    }

    /**
     * 删除书籍
     */
    fun deleteBook(postData: String?): ReturnData {
        val returnData = ReturnData()
        GSON.fromJsonObject<Book>(postData).getOrNull()?.let { book ->
            // web 端传来的是搜索/阅读用的轻量 Book，清缓存要按库里的记录拿缓存目录名
            val shelfBook = appDb.bookDao.getBook(book.bookUrl) ?: book
            BookDeletion.execute(shelfBook)
            // 移出书架要连缓存一起清，否则清单会让这份缓存一直留在磁盘上
            BookHelp.clearCache(shelfBook)
            return returnData.setData("")
        }
        return returnData.setErrorMsg("格式不对")
    }

    /**
     * 保存进度
     */
    suspend fun saveBookProgress(postData: String?): ReturnData {
        val returnData = ReturnData()
        GSON.fromJsonObject<BookProgress>(postData)
            .onFailure { it.printOnDebug() }
            .getOrNull()?.let { bookProgress ->
                return ProgressOrder.save(bookProgress.name, bookProgress.author) {
                    val dao = appDb.bookDao
                    val url = dao.getBook(bookProgress.name, bookProgress.author)?.bookUrl
                        ?: return@save returnData.setErrorMsg("书籍不存在")
                    with(bookProgress) {
                        if (dao.saveWebProgress(url, durChapterIndex, durChapterPos, durChapterTitle, durChapterTime) != 1) {
                            return@save returnData.setErrorMsg("进度保存失败")
                        }
                        if (ReadBook.book?.bookUrl == url) ReadBook.webBookProgress = bookProgress
                        var uploaded = false
                        AppWebDav.uploadBookProgress(bookProgress) { uploaded = true }
                        if (uploaded) dao.markWebProgressSynced(
                            url, durChapterIndex, durChapterPos, durChapterTitle, durChapterTime, System.currentTimeMillis(),
                        )
                    }
                    returnData.setData("")
                }
            }
        return returnData.setErrorMsg("格式不对")
    }

    /**
     * 添加本地书籍
     */
    fun addLocalBook(
        parameters: Map<String, List<String>>,
        files: Map<String, String>,
    ): ReturnData {
        val returnData = ReturnData()
        val fileName = parameters["fileName"]?.firstOrNull()
            ?: return returnData.setErrorMsg("fileName 不能为空")
        val fileData = files["fileData"]
            ?: return returnData.setErrorMsg("fileData 不能为空")
        kotlin.runCatching {
            val uri = LocalBook.saveBookFile(File(fileData).inputStream(), fileName)
            LocalBook.importFile(uri)
        }.onFailure {
            // 浏览器传书失败时也在应用内提示，便于本机用户得知导入结果。
            appCtx.toastOnUi("Web传书失败：${it.localizedMessage ?: "未知错误"}")
            return when (it) {
                is NoBooksDirException -> returnData.setErrorMsg("未设置书籍保存位置，请在App设置中设置")
                is SecurityException -> returnData.setErrorMsg("需重新设置书籍保存位置!")
                else -> returnData.setErrorMsg("保存书籍错误\n${it.localizedMessage}")
            }
        }.onSuccess { book ->
            appCtx.toastOnUi("《${book.name}》添加书架成功")
            postEvent(EventBus.BOOKSHELF_REFRESH, "") // 通知书架重新读取列表，显示刚导入的本地书籍。
            postEvent(EventBus.UP_BOOKSHELF, "")
        }
        return returnData.setData(true)
    }

    /**
     * 保存web阅读界面配置
     */
    fun saveWebReadConfig(postData: String?): ReturnData {
        val returnData = ReturnData()
        postData?.let {
            CacheManager.put("webReadConfig", postData)
        } ?: CacheManager.delete("webReadConfig")
        return returnData.setData("")
    }

    /**
     * 获取web阅读界面配置
     */
    fun getWebReadConfig(): ReturnData {
        val returnData = ReturnData()
        val data = CacheManager.get("webReadConfig")
            ?: return returnData.setErrorMsg("没有配置")
        return returnData.setData(data)
    }
}
