package io.legado.app.ui.book.read

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.MutableLiveData
import io.legado.app.R
import io.legado.app.base.BaseViewModel
import io.legado.app.constant.AppLog
import io.legado.app.constant.BookType
import io.legado.app.constant.EventBus
import io.legado.app.help.book.BookDeletion
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookProgress
import io.legado.app.domain.model.TocRefreshResult
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.AppWebDav
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isLocalModified
import io.legado.app.help.book.SourceChangeCacheMigrator
import io.legado.app.help.book.removeType
import io.legado.app.help.book.simulatedTotalChapterNum
import io.legado.app.help.book.snapshotForSourceChange
import io.legado.app.help.config.AppConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.model.ImageProvider
import io.legado.app.model.ReadAloud
import io.legado.app.model.ReadBook
import io.legado.app.model.SourceCallBack
import io.legado.app.model.localBook.LocalBook
import io.legado.app.model.webBook.WebBook
import io.legado.app.service.BaseReadAloudService
import io.legado.app.ui.book.read.page.entities.TextChapter
import io.legado.app.ui.book.searchContent.SearchResult
import io.legado.app.utils.DocumentUtils
import io.legado.app.utils.FileUtils
import io.legado.app.utils.isContentScheme
import io.legado.app.utils.mapParallelSafe
import io.legado.app.utils.postEvent
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onEmpty
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.takeWhile
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream

/**
 * 阅读界面数据处理
 */
class ReadBookViewModel(application: Application) : BaseViewModel(application) {
    val permissionDenialLiveData = MutableLiveData<Int>()
    var isInitFinish = false
    var searchContentQuery = ""
    var searchResultList: List<SearchResult>? = null
    var searchResultIndex: Int = 0
    private var changeSourceCoroutine: Coroutine<*>? = null

    init {
        AppConfig.detectClickArea()
    }

    fun initReadBookConfig(intent: Intent) {
        val bookUrl = intent.getStringExtra("bookUrl")
        val book = when {
            bookUrl.isNullOrEmpty() -> appDb.bookDao.lastReadBook
            else -> appDb.bookDao.getBook(bookUrl)
        } ?: return
        ReadBook.upReadBookConfig(book)
    }

    /**
     * 初始化
     */
    fun initData(intent: Intent, success: (() -> Unit)? = null) {
        AppLog.putReaderDebug("ReadBookViewModel.initData 开始, bookUrl=${intent.getStringExtra("bookUrl")}")
        execute {
            ReadBook.inBookshelf = intent.getBooleanExtra("inBookshelf", true)
            ReadBook.chapterChanged = intent.getBooleanExtra("chapterChanged", false)
            val bookUrl = intent.getStringExtra("bookUrl")
            val book = when {
                bookUrl.isNullOrEmpty() -> appDb.bookDao.lastReadBook
                else -> appDb.bookDao.getBook(bookUrl)
            } ?: ReadBook.book
            when {
                book != null -> initBook(book)
                else -> {
                    ReadBook.upMsg(context.getString(R.string.no_book))
                    AppLog.put("未找到书籍\nbookUrl:$bookUrl")
                }
            }
            val index = intent.getIntExtra("index", -1)
            val chapterPos = intent.getIntExtra("chapterPos", -1)
            if (index >= 0 && chapterPos >= 0) { // 从书签打开的正文，有进度传递
                ReadBook.saveCurrentBookProgress() // 启用恢复进度提示
                openChapter(index, chapterPos)
            }
        }.onSuccess {
            success?.invoke()
        }.onError {
            val msg = "初始化数据失败\n${it.localizedMessage}"
            ReadBook.upMsg(msg)
            AppLog.put(msg, it)
        }.onFinally {
            ReadBook.saveRead()
        }
    }

    private suspend fun initBook(original: Book) {
        val isSameBook = ReadBook.book?.bookUrl == original.bookUrl
        if (isSameBook) {
            ReadBook.upData(original)
        } else {
            ReadBook.resetData(original)
        }
        isInitFinish = true
        val needsToc = ReadBook.chapterSize == 0 || original.isLocalModified()
        val oldBook = if (needsToc) original.copy(readConfig = original.readConfig?.copy()) else original
        var book = if (needsToc) original.copyForToc() else original
        if (!book.isLocal && book.tocUrl.isEmpty() && !loadBookInfo(book)) {
            return
        }
        if (book.isLocal && !checkLocalBookFileExist(book)) {
            return
        }
        if (needsToc) {
            // 根据设置选择目录加载方式
            if (AppConfig.isTocPartialLoad && !book.isLocal) {
                // 渐进加载：目录边加载边展示，加载到阅读位置即可进入正文
                val (result, contentLoaded) = loadChapterListProgressive(oldBook, book)
                book = result ?: return
                if (contentLoaded) {
                    // 渐进加载已提前进入正文，跳过后续的loadContent，直接执行进度同步等收尾逻辑
                    if (ReadBook.chapterChanged) {
                        ReadBook.chapterChanged = false
                    } else if (ReadBook.inBookshelf) {
                        if (AppConfig.syncBookProgressPlus) {
                            ReadBook.syncProgress({ progress -> ReadBook.callBack?.sureNewProgress(progress) })
                        } else {
                            syncBookProgress(book)
                        }
                    }
                    if (!book.isLocal && ReadBook.bookSource == null) {
                        autoChangeSource(book.name, book.author)
                        return
                    }
                    return
                }
            } else {
                // 完整加载：等待目录全部加载完再进入正文（原有行为）
                book = loadChapterListAwait(oldBook, book) ?: return
            }
        }
        ReadBook.upMsg(null)
        if (!isSameBook) {
            ReadBook.loadContent(resetPageOffset = true) {
                ReadBook.bookSource?.let {
                    SourceCallBack.callBackBook(SourceCallBack.START_READ, it, book, ReadBook.curTextChapter?.chapter)
                }
            }
        } else {
            ReadBook.loadOrUpContent {
                ReadBook.bookSource?.let {
                    SourceCallBack.callBackBook(SourceCallBack.START_READ, it, book, ReadBook.curTextChapter?.chapter)
                }
            }
        }
        if (ReadBook.chapterChanged) {
            // 有章节跳转不同步阅读进度
            ReadBook.chapterChanged = false
        } else if (!(isSameBook && BaseReadAloudService.isRun) && ReadBook.inBookshelf) {
            if (AppConfig.syncBookProgressPlus) {
                ReadBook.syncProgress({ progress -> ReadBook.callBack?.sureNewProgress(progress) })
            } else {
                syncBookProgress(book)
            }
        }
        if (!book.isLocal && ReadBook.bookSource == null) {
            autoChangeSource(book.name, book.author)
            return
        }
    }

    private fun checkLocalBookFileExist(book: Book): Boolean {
        try {
            LocalBook.getBookInputStream(book).use { }
            return true
        } catch (e: Throwable) {
            ReadBook.upMsg("打开本地书籍出错: ${e.localizedMessage}")
            if (e is SecurityException || e is FileNotFoundException) {
                permissionDenialLiveData.postValue(0)
            }
            return false
        }
    }

    /**
     * 加载详情页
     */
    private suspend fun loadBookInfo(book: Book): Boolean {
        val source = ReadBook.bookSource ?: return true
        try {
            WebBook.getBookInfoAwait(source, book, canReName = false)
            return true
        } catch (e: Throwable) {
            currentCoroutineContext().ensureActive()
            ReadBook.upMsg("详情页出错: ${e.localizedMessage}")
            return false
        }
    }

    /**
     * 加载目录
     */
    fun loadChapterList(book: Book) {
        execute {
            if (loadChapterListAwait(book.copy(readConfig = book.readConfig?.copy()), book.copyForToc()) != null) {
                ReadBook.upMsg(null)
            }
        }
    }

    // 解析可能改写书籍 URL，提交前不要污染阅读器当前持有的书；copy 不含详情页缓存。
    private fun Book.copyForToc() = copy(readConfig = readConfig?.copy()).also {
        it.tocHtml = tocHtml
        it.infoHtml = infoHtml
    }

    private suspend fun loadChapterListAwait(oldBook: Book, book: Book): Book? {
        if (book.isLocal) {
            kotlin.runCatching {
                val chapters = LocalBook.getChapterList(book)
                return if (publishToc(oldBook, book, chapters) == TocRefreshResult.COMMITTED) book else null
            }.onFailure {
                currentCoroutineContext().ensureActive()
                when (it) {
                    is SecurityException, is FileNotFoundException -> {
                        permissionDenialLiveData.postValue(1)
                    }

                    else -> {
                        AppLog.put("LoadTocError:${it.localizedMessage}", it)
                        ReadBook.upMsg("LoadTocError:${it.localizedMessage}")
                    }
                }
                return null
            }
        } else {
            ReadBook.bookSource?.let {
                WebBook.getChapterListAwait(it, book, true)
                    .onSuccess { cList ->
                        return if (publishToc(oldBook, book, cList) == TocRefreshResult.COMMITTED) book else null
                    }.onFailure {
                        currentCoroutineContext().ensureActive()
                        return cachedToc(oldBook)
                    }
            }
        }
        return book
    }

    /** 只发布事务成功的快照，目录地址发生变化时在提交后迁移缓存。 */
    private suspend fun publishToc(
        previous: Book,
        book: Book,
        chapters: List<BookChapter>,
        incremental: Boolean = false,
    ): TocRefreshResult {
        currentCoroutineContext().ensureActive()
        val result = appDb.bookChapterDao.refreshBatchForBook(book, chapters, previous.bookUrl, incremental, previous)
        if (result != TocRefreshResult.COMMITTED) return result
        if (previous.bookUrl != book.bookUrl) BookHelp.updateCacheFolder(previous, book)
        if (ReadBook.book?.bookUrl != previous.bookUrl) return TocRefreshResult.REJECTED
        ReadBook.onChapterListUpdated(book, loadContent = !incremental, isIncremental = incremental)
        return TocRefreshResult.COMMITTED
    }

    /** 解析失败可能已经改写请求对象，回退只认最后一次提交的地址及数据库中的书籍信息。 */
    private fun cachedToc(previous: Book): Book? {
        if (ReadBook.book?.bookUrl != previous.bookUrl) return null
        val cached = appDb.bookDao.getBook(previous.bookUrl)
        if (cached != null && cached.origin == previous.origin &&
            appDb.bookChapterDao.getChapter(previous.bookUrl, cached.durChapterIndex) != null
        ) {
            ReadBook.onChapterListUpdated(cached)
            ReadBook.upMsg(context.getString(R.string.toc_load_failed_using_cache))
            return cached
        }
        ReadBook.upMsg(context.getString(R.string.error_load_toc))
        return null
    }

    /**
     * 渐进式加载目录
     *
     * 通过 Flow 逐页收集目录，每收到一批章节就保存到数据库并刷新目录视图。
     * 当已加载的章节覆盖到当前阅读位置时，立即加载正文内容，无需等待目录全部加载完。
     * 剩余目录页继续在后台加载，每页完成后增量更新目录视图。
     *
     * @return 已提交或回退的书籍（失败时为空），以及是否已提前加载正文。
     */
    private suspend fun loadChapterListProgressive(oldBook: Book, book: Book): Pair<Book?, Boolean> {
        val source = ReadBook.bookSource ?: return oldBook to false
        var previous = oldBook
        var published: Book? = null
        var hasEnteredContent = false
        var rejected = false
        try {
            WebBook.getChapterListFlow(source, book, true).takeWhile { partial ->
                if (partial.chapters.isEmpty()) return@takeWhile true
                val chapters = partial.chapters
                // 解析器仍会写入 book，每批单独发布，下一批从上次提交的 URL 接续。
                val snapshot = book.copy(readConfig = book.readConfig?.copy())
                when (publishToc(previous, snapshot, chapters, incremental = !partial.isComplete)) {
                    TocRefreshResult.DEFERRED -> return@takeWhile true
                    TocRefreshResult.REJECTED -> {
                        rejected = true
                        return@takeWhile false
                    }
                    TocRefreshResult.COMMITTED -> Unit
                }
                published = snapshot
                previous = snapshot.copy(readConfig = snapshot.readConfig?.copy())
                if (!partial.isComplete && !hasEnteredContent && snapshot.durChapterIndex < chapters.size) {
                    hasEnteredContent = true
                    ReadBook.upMsg(null)
                    ReadBook.loadContent(resetPageOffset = true) {
                        ReadBook.bookSource?.let {
                            SourceCallBack.callBackBook(SourceCallBack.START_READ, it, snapshot, ReadBook.curTextChapter?.chapter)
                        }
                    }
                }
                true
            }.collect()
            if (rejected) return null to false
        } catch (e: Throwable) {
            currentCoroutineContext().ensureActive()
            if (!hasEnteredContent) return cachedToc(previous) to false
        }
        return (published ?: cachedToc(previous)) to hasEnteredContent
    }

    /**
     * 同步进度
     */
    fun syncBookProgress(
        book: Book,
        alertSync: ((progress: BookProgress) -> Unit)? = null,
    ) {
        if (!AppConfig.syncBookProgress) return
        val session = ReadBook.progressGuard.capture(book)
        execute {
            AppWebDav.getBookProgress(book)
        }.onError {
            AppLog.put("拉取阅读进度失败《${book.name}》\n${it.localizedMessage}", it)
        }.onSuccess { progress ->
            synchronized(ReadBook.progressGuard) {
                progress ?: return@onSuccess
                if (!ReadBook.progressGuard.matches(session, progress)) return@onSuccess
                if (progress.durChapterIndex == book.durChapterIndex && progress.durChapterPos == book.durChapterPos) {
                    return@onSuccess
                }
                if (progress.durChapterIndex < book.durChapterIndex ||
                    (
                        progress.durChapterIndex == book.durChapterIndex &&
                            progress.durChapterPos < book.durChapterPos
                        )
                ) {
                    alertSync?.invoke(progress)
                } else if (progress.durChapterIndex < book.simulatedTotalChapterNum()) {
                    if (!ReadBook.setProgress(progress, session)) return@onSuccess
                    AppLog.putReaderDebug("自动同步阅读进度成功《${book.name}》 ${progress.durChapterTitle}")
                    context.toastOnUi("已同步最新阅读进度")
                }
            }
        }
    }

    /**
     * 换源
     */
    fun changeTo(book: Book, toc: List<BookChapter>) {
        changeSourceCoroutine?.cancel()
        val previous = ReadBook.book?.snapshotForSourceChange() ?: return
        val target = book.snapshotForSourceChange()
        val chapters = toc.map { it.copy() }
        changeSourceCoroutine = execute {
            target.removeType(BookType.updateError)
            val migrated = previous.migrateTo(target, chapters)
            val oldChapterSnapshot = appDb.bookChapterDao.getChapterList(previous.bookUrl)
            if (!appDb.bookChapterDao.replaceForSourceChange(previous, migrated, chapters)) {
                throw NoStackTraceException("原书或目标书源已变化，换源结果未提交")
            }
            SourceChangeCacheMigrator.migrate(previous, migrated, chapters, oldChapterSnapshot = oldChapterSnapshot)
            if (ReadBook.book?.bookUrl != previous.bookUrl) return@execute
            ReadBook.resetData(migrated)
            ReadBook.upMsg(null)
            ReadBook.loadContent(resetPageOffset = true)
        }.onError {
            AppLog.put("换源失败\n$it", it, true)
            ReadBook.upMsg(null)
        }.onSuccess {
            postEvent(EventBus.SOURCE_CHANGED, target.bookUrl)
        }
    }

    /**
     * 自动换源
     */
    private fun autoChangeSource(name: String, author: String) {
        if (!AppConfig.autoChangeSource) return
        execute {
            val sources = appDb.bookSourceDao.allTextEnabledPart
            flow {
                for (source in sources) {
                    source.getBookSource()?.let {
                        emit(it)
                    }
                }
            }.onStart {
                ReadBook.upMsg(context.getString(R.string.source_auto_changing))
            }.mapParallelSafe(AppConfig.threadCount) { source ->
                val book = WebBook.preciseSearchAwait(source, name, author).getOrThrow()
                if (book.tocUrl.isEmpty()) {
                    WebBook.getBookInfoAwait(source, book)
                }
                val toc = WebBook.getChapterListAwait(source, book).getOrThrow()
                val chapter = toc.getOrElse(book.durChapterIndex) {
                    toc.last()
                }
                val nextChapter = toc.getOrElse(chapter.index) {
                    toc.first()
                }
                WebBook.getContentAwait(
                    bookSource = source,
                    book = book,
                    bookChapter = chapter,
                    nextChapterUrl = nextChapter.url,
                )
                book to toc
            }.take(1).onEach { (book, toc) ->
                changeTo(book, toc)
            }.onEmpty {
                throw NoStackTraceException("没有合适书源")
            }.onCompletion {
                ReadBook.upMsg(null)
            }.catch {
                AppLog.put("自动换源失败\n${it.localizedMessage}", it)
                context.toastOnUi("自动换源失败\n${it.localizedMessage}")
            }.collect()
        }
    }

    fun openChapter(index: Int, durChapterPos: Int = 0, success: (() -> Unit)? = null) {
        ReadBook.openChapter(index, durChapterPos, success = success)
    }

    fun removeFromBookshelf(success: (() -> Unit)?) {
        val book = ReadBook.book
        Coroutine.async {
            book?.let {
                BookDeletion.execute(it)
                // 移出书架要连缓存一起清，否则清单会让这份缓存一直留在磁盘上
                BookHelp.clearCache(it)
            }
        }.onSuccess {
            success?.invoke()
        }
    }

    fun upBookSource(success: (() -> Unit)?) {
        execute {
            ReadBook.book?.let { book ->
                ReadBook.bookSource = appDb.bookSourceDao.getBookSource(book.origin)
            }
        }.onSuccess {
            success?.invoke()
        }
    }

    fun refreshContentDur(book: Book) {
        execute {
            appDb.bookChapterDao.getChapter(book.bookUrl, ReadBook.durChapterIndex)
                ?.let { chapter ->
                    BookHelp.delContent(book, chapter)
                    ReadBook.loadContent(ReadBook.durChapterIndex, resetPageOffset = false)
                }
        }
    }

    fun refreshContentAfter(book: Book) {
        execute {
            appDb.bookChapterDao.getChapterList(
                book.bookUrl,
                ReadBook.durChapterIndex,
                book.totalChapterNum,
            ).forEach { chapter ->
                BookHelp.delContent(book, chapter)
            }
            ReadBook.loadContent(false)
        }
    }

    fun refreshContentAll(book: Book) {
        execute {
            BookHelp.clearCache(book)
            ReadBook.loadContent(false)
        }
    }

    /**
     * 保存内容
     */
    fun saveContent(book: Book, content: String) {
        execute {
            appDb.bookChapterDao.getChapter(book.bookUrl, ReadBook.durChapterIndex)
                ?.let { chapter ->
                    BookHelp.saveText(book, chapter, content)
                    ReadBook.loadContent(ReadBook.durChapterIndex, resetPageOffset = false)
                }
        }
    }

    /**
     * 反转内容
     */
    fun reverseContent(book: Book) {
        execute {
            val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, ReadBook.durChapterIndex)
                ?: return@execute
            val content = BookHelp.getContent(book, chapter) ?: return@execute
            BookHelp.saveText(book, chapter, reverseContentCodePoints(content))
            ReadBook.loadContent(ReadBook.durChapterIndex, resetPageOffset = false)
        }
    }

    /**
     * 内容搜索跳转
     */
    fun searchResultPositions(
        textChapter: TextChapter,
        searchResult: SearchResult,
    ): Array<Int> {
        // 计算搜索结果所在的页索引
        val pages = textChapter.pages
        val content = textChapter.getContent()
        var queryLength = searchContentQuery.length

        var index: Int
        if (searchResult.isRegex) {
            val regex = Regex(searchContentQuery)
            val matches = regex.findAll(content)
            val match = matches.elementAtOrNull(searchResult.resultCountWithinChapter)
            queryLength = match?.value?.length ?: 0
            index = match?.range?.first ?: -1
        } else {
            var count = 0
            index = content.indexOf(searchContentQuery)
            while (count != searchResult.resultCountWithinChapter) {
                index = content.indexOf(searchContentQuery, index + queryLength)
                count += 1
            }
        }
        val contentPosition = index
        var pageIndex = 0
        var length = pages[pageIndex].text.length
        while (length < contentPosition && pageIndex + 1 < pages.size) {
            pageIndex += 1
            length += pages[pageIndex].text.length
        }

        // 计算搜索结果在当前页中的行索引
        val currentPage = pages[pageIndex]
        val curTextLines = currentPage.lines
        var lineIndex = 0
        var curLine = curTextLines[lineIndex]
        length = length - currentPage.text.length + curLine.text.length
        if (curLine.isParagraphEnd) length++
        while (length <= contentPosition && lineIndex + 1 < curTextLines.size) {
            lineIndex += 1
            curLine = curTextLines[lineIndex]
            length += curLine.text.length
            if (curLine.isParagraphEnd) length++
        }

        // 计算搜索结果在当前行中的字符索引
        val currentLine = currentPage.lines[lineIndex]
        var curLineLength = currentLine.text.length
        if (currentLine.isParagraphEnd) curLineLength++
        length -= curLineLength

        val charIndex = contentPosition - length
        var addLine = 0
        var charIndex2 = 0
        // 搜索结果跨行时，计算下一行中的结束位置
        if ((charIndex + queryLength) > curLineLength) {
            addLine = 1
            charIndex2 = charIndex + queryLength - curLineLength - 1
        }
        // 搜索结果跨过当前页末行时，标记跨页并记录结束位置
        if ((lineIndex + addLine + 1) > currentPage.lines.size) {
            addLine = -1
            charIndex2 = charIndex + queryLength - curLineLength - 1
        }
        return arrayOf(pageIndex, lineIndex, charIndex, addLine, charIndex2, queryLength)
    }

    /**
     * 翻转删除重复标题
     */
    fun reverseRemoveSameTitle() {
        execute {
            val book = ReadBook.book ?: return@execute
            val textChapter = ReadBook.curTextChapter ?: return@execute
            BookHelp.setRemoveSameTitle(
                book,
                textChapter.chapter,
                !textChapter.sameTitleRemoved,
            )
            ReadBook.loadContent(ReadBook.durChapterIndex)
        }
    }

    /**
     * 刷新图片
     */
    fun refreshImage(src: String) {
        execute {
            ReadBook.book?.let { book ->
                val vFile = BookHelp.getImage(book, src)
                ImageProvider.bitmapLruCache.remove(vFile.absolutePath)
                vFile.delete()
            }
        }.onFinally {
            ReadBook.loadContent(false)
        }
    }

    /**
     * 保存图片
     */
    fun saveImage(src: String?, uri: Uri) {
        src ?: return
        val book = ReadBook.book ?: return
        execute {
            val image = BookHelp.getImage(book, src)
            FileInputStream(image).use { input ->
                if (uri.isContentScheme()) {
                    DocumentFile.fromTreeUri(context, uri)?.let { doc ->
                        val imageDoc = DocumentUtils.createFileIfNotExist(doc, image.name)!!
                        context.contentResolver.openOutputStream(imageDoc.uri)!!.use { output ->
                            input.copyTo(output)
                        }
                    }
                } else {
                    val dir = File(uri.path ?: uri.toString())
                    val file = FileUtils.createFileIfNotExist(dir, image.name)
                    FileOutputStream(file).use { output ->
                        input.copyTo(output)
                    }
                }
            }
        }.onError {
            AppLog.put("保存图片出错\n${it.localizedMessage}", it)
            context.toastOnUi("保存图片出错\n${it.localizedMessage}")
        }
    }

    /**
     * 替换规则变化
     */
    fun replaceRuleChanged() {
        execute {
            ReadBook.book?.let {
                ContentProcessor.get(it.name, it.origin).upReplaceRules()
                ReadBook.loadContent(resetPageOffset = false)
            }
        }
    }

    fun disableSource() {
        execute {
            ReadBook.bookSource?.let {
                it.enabled = false
                appDb.bookSourceDao.update(it)
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        if (BaseReadAloudService.isRun && BaseReadAloudService.pause) {
            ReadAloud.stop(context)
        }
    }
}
