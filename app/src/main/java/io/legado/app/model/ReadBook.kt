package io.legado.app.model

import io.legado.app.constant.AppLog
import io.legado.app.constant.EventBus
import io.legado.app.constant.PageAnim.scrollPageAnim
import io.legado.app.constant.ReadConstants
import io.legado.app.data.appDb
import io.legado.app.data.repository.CardReviewGatewayFactory
import io.legado.app.data.repository.CardReviewRuleMapper
import io.legado.app.domain.model.ReviewCardRequest
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookProgress
import io.legado.app.data.entities.BookSource
import io.legado.app.di.provideReadingLayout
import io.legado.app.help.AppWebDav
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.book.isImage
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isPdf
import io.legado.app.help.book.isSameNameAuthor
import io.legado.app.help.book.readSimulating
import io.legado.app.help.book.simulatedTotalChapterNum
import io.legado.app.help.book.update
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.globalExecutor
import io.legado.app.model.localBook.TextFile
import io.legado.app.model.webBook.LazyContentCallback
import io.legado.app.model.webBook.LazyContentManager
import io.legado.app.model.webBook.ReviewCardResponseCapture
import io.legado.app.model.webBook.WebBook
import io.legado.app.service.BaseReadAloudService
import io.legado.app.service.CacheBookService
import io.legado.app.ui.book.read.page.entities.TextChapter
import io.legado.app.ui.book.read.page.provider.LayoutProgressListener
import io.legado.app.utils.postEvent
import io.legado.app.utils.stackTraceStr
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min


@Suppress("MemberVisibilityCanBePrivate")
object ReadBook : CoroutineScope by MainScope() {
    internal var chapterLayout: ReadingLayoutPort = provideReadingLayout()
    internal val progressGuard = ReadingProgressGuard()
    private val tocRefresh = ReaderTocRefresh(progressGuard)
    var book: Book? = null
        set(value) {
            synchronized(progressGuard) {
                progressGuard.onBookChanged(value)
                ReaderCardScope.active.onBookChanged(value?.bookUrl)
                field = value
            }
        }
    var callBack: CallBack? = null
    var inBookshelf = false
    var chapterSize = 0
    var simulatedChapterSize = 0
    var durChapterIndex = 0
    var durChapterPos = 0
    var isLocalBook = true
    var chapterChanged = false
    var prevTextChapter: TextChapter? = null
    var curTextChapter: TextChapter? = null
    var nextTextChapter: TextChapter? = null
    var bookSource: BookSource? = null
    var msg: String? = null
    private var suppressReadAloudRestartChapterIndex: Int? = null
    private val loadingChapters = arrayListOf<Int>()

    /**
     * 记录已排版章节对应的夜间主题状态。
     * Activity 重建后 upData 据此判断主题是否切换，若切换则清除已排版章节，
     * 确保高亮规则的 themeScope 按新主题重新匹配。
     */
    private var lastLayoutNightTheme: Boolean = false
    private val reviewCardLayouts = ConcurrentHashMap<Int, Any>()
    private data class CardAnchor(val bookUrl: String, val chapter: Int, val position: Int, val body: Int)
    @Volatile private var cardAnchor: CardAnchor? = null
    private val chapterLoadingJobs = ConcurrentHashMap<Int, Coroutine<*>>()
    private val prevChapterLoadingLock = Mutex()
    private val curChapterLoadingLock = Mutex()
    private val nextChapterLoadingLock = Mutex()
    var readStartTime: Long = System.currentTimeMillis()

    /* 跳转进度前进度记录 */
    var lastBookProgress: BookProgress? = null

    /* web端阅读进度记录 */
    var webBookProgress: BookProgress? = null

    var preDownloadTask: Job? = null
    val downloadedChapters: MutableSet<Int> = ConcurrentHashMap.newKeySet()
    val downloadFailChapters = ConcurrentHashMap<Int, Int>()
    var contentProcessor: ContentProcessor? = null
    val downloadScope = CoroutineScope(SupervisorJob() + IO)
    val preDownloadSemaphore = Semaphore(ReadConstants.PRE_DOWNLOAD_CONCURRENCY)
    val executor = globalExecutor

    /**
     * 重置数据
     * @param book 书籍
     */
    fun resetData(book: Book) {
        progressGuard.invalidate()
        releaseAndCancel()
        // 换书前落库上一本书未入库的阅读会话
        ReadSessionRecorder.flush()
        ReadBook.book = book
        readStartTime = System.currentTimeMillis()
        chapterSize = appDb.bookChapterDao.getChapterCount(book.bookUrl)
        simulatedChapterSize = if (book.readSimulating()) {
            book.simulatedTotalChapterNum()
        } else {
            chapterSize
        }
        contentProcessor = ContentProcessor.get(book)
        durChapterIndex = book.durChapterIndex
        durChapterPos = book.durChapterPos
        isLocalBook = book.isLocal
        clearTextChapter()
        lastLayoutNightTheme = AppConfig.isNightTheme
        callBack?.upContent()
        callBack?.upMenuView()
        callBack?.upPageAnim()
        upWebBook(book)
        lastBookProgress = null
        webBookProgress = null
        TextFile.clear()
        synchronized(this) {
            loadingChapters.clear()
            downloadedChapters.clear()
            downloadFailChapters.clear()
        }
    }

    /**
     * 更新数据
     * @param book 书籍
     */
    fun upData(book: Book) {
        releaseAndCancel()
        ReadBook.book = book
        chapterSize = appDb.bookChapterDao.getChapterCount(book.bookUrl)
        simulatedChapterSize = if (book.readSimulating()) {
            book.simulatedTotalChapterNum()
        } else {
            chapterSize
        }
        // 主题切换后高亮规则的 themeScope 需要按新主题重新匹配，
        // 因此检测到主题变化时必须清除已排版章节，使后续 loadOrUpContent 走重新排版路径。
        if (lastLayoutNightTheme != AppConfig.isNightTheme) {
            clearTextChapter()
            lastLayoutNightTheme = AppConfig.isNightTheme
        }
        if (durChapterIndex != book.durChapterIndex) {
            durChapterIndex = book.durChapterIndex
            durChapterPos = book.durChapterPos
            clearTextChapter()
        }
        if (curTextChapter?.isCompleted == false) {
            curTextChapter?.cancelLayout()
            curTextChapter = null
        }
        if (nextTextChapter?.isCompleted == false) {
            nextTextChapter?.cancelLayout()
            nextTextChapter = null
        }
        if (prevTextChapter?.isCompleted == false) {
            prevTextChapter?.cancelLayout()
            prevTextChapter = null
        }
        callBack?.upMenuView()
        upWebBook(book)
        synchronized(this) {
            loadingChapters.clear()
            downloadedChapters.clear()
            downloadFailChapters.clear()
        }
    }

    /**
     * 更新网络书籍
     * @param book 书籍
     */
    fun upWebBook(book: Book) {
        if (book.isLocal) {
            bookSource = null
            if (book.getImageStyle().isNullOrBlank() && (book.isImage || book.isPdf)) {
                book.setImageStyle(Book.imgStyleFull)
            }
        } else {
            appDb.bookSourceDao.getBookSource(book.origin)?.let {
                bookSource = it
                if (book.getImageStyle().isNullOrBlank()) {
                    var imageStyle = it.getContentRule().imageStyle
                    if (imageStyle.isNullOrBlank() && (book.isImage || book.isPdf)) {
                        imageStyle = Book.imgStyleFull
                    }
                    book.setImageStyle(imageStyle)
                    if (imageStyle.equals(Book.imgStyleSingle, true)) {
                        book.setPageAnim(0)
                    }
                }
            } ?: let {
                bookSource = null
            }
        }
    }

    /**
     * 更新阅读配置
     * @param book 书籍
     */
    fun upReadBookConfig(book: Book) {
        val oldIndex = ReadBookConfig.styleSelect
        ReadBookConfig.isComic = book.isImage
        if (oldIndex != ReadBookConfig.styleSelect) {
            postEvent(EventBus.UP_CONFIG, arrayListOf(1, 2, 5))
            if (AppConfig.readBarStyleFollowPage) {
                postEvent(EventBus.UPDATE_READ_ACTION_BAR, true)
            }
        }
    }

    /** 云进度的校验与应用必须和换书互斥。 */
    internal fun setProgress(progress: BookProgress, session: ReadingProgressSession): Boolean =
        progressGuard.runIfCurrent(session, progress) { setProgress(progress) }

    /**
     * 设置进度
     * @param progress 书籍进度
     */
    fun setProgress(progress: BookProgress) {
        if (progress.durChapterIndex < chapterSize &&
            (durChapterIndex != progress.durChapterIndex
                    || durChapterPos != progress.durChapterPos)
        ) {
            durChapterIndex = progress.durChapterIndex
            durChapterPos = progress.durChapterPos
            saveRead()
            clearTextChapter()
            callBack?.upContent()
            loadContent(resetPageOffset = true)
        }
    }

    /**
     * 暂时保存跳转前进度
     */
    fun saveCurrentBookProgress() {
        if (lastBookProgress != null) return //避免进度条连续跳转不能覆盖最初的进度记录
        lastBookProgress = book?.let { BookProgress(it) }
    }

    /**
     * 恢复跳转前进度
     */
    fun restoreLastBookProgress() {
        lastBookProgress?.let {
            setProgress(it)
            lastBookProgress = null
        }
    }

    /**
     * 清除文本章节
     */
    fun clearTextChapter() {
        cardAnchor = null
        reviewCardLayouts.clear()
        clearExpiredChapterLoadingJob(true)
        clearAdjacentTextChapters()
        curTextChapter?.cancelLayout()
        curTextChapter = null
    }

    /** 相邻章节因配置或尺寸变化失效时，先终止其任务再丢弃，当前章由调用方决定是否重排。 */
    fun clearAdjacentTextChapters() {
        prevTextChapter?.cancelLayout()
        nextTextChapter?.cancelLayout()
        prevTextChapter = null
        nextTextChapter = null
    }

    /**
     * 检测主题是否与已排版章节的主题不同。
     * 若不同，清除已排版章节并更新记录，返回 true 表示需要重新排版。
     * 用于 Activity 从后台恢复（未重建）但主题已切换的场景。
     */
    fun clearTextChapterIfThemeChanged(): Boolean {
        return if (lastLayoutNightTheme != AppConfig.isNightTheme) {
            clearTextChapter()
            lastLayoutNightTheme = AppConfig.isNightTheme
            true
        } else {
            false
        }
    }

    /**
     * 清除搜索结果
     */
    fun clearSearchResult() {
        curTextChapter?.clearSearchResult()
        prevTextChapter?.clearSearchResult()
        nextTextChapter?.clearSearchResult()
    }

    /**
     * 上传进度
     * @param toast 是否显示提示
     * @param successAction 成功回调
     */
    fun uploadProgress(toast: Boolean = false, successAction: (() -> Unit)? = null) {
        book?.let {
            launch(IO) {
                AppWebDav.uploadBookProgress(it, toast) {
                    successAction?.invoke()
                }
                ensureActive()
                it.update()
            }
        }
    }

    /**
     * 同步阅读进度
     * 如果当前进度快于服务器进度或者没有进度进行上传，如果慢与服务器进度则执行传入动作
     */
    fun syncProgress(
        newProgressAction: ((progress: BookProgress) -> Unit)? = null,
        uploadSuccessAction: (() -> Unit)? = null,
        syncSuccessAction: (() -> Unit)? = null
    ) {
        if (!AppConfig.syncBookProgress) return
        val book = book ?: return
        val session = progressGuard.capture(book)
        Coroutine.async(this, start = CoroutineStart.LAZY) {
            AppWebDav.getBookProgress(book)
        }.onError {
            AppLog.put("拉取阅读进度失败", it)
        }.onSuccess { progress ->
            synchronized(progressGuard) {
                if (!progressGuard.matches(session, progress)) return@onSuccess
                if (progress == null || progress.durChapterIndex < book.durChapterIndex ||
                    (progress.durChapterIndex == book.durChapterIndex
                            && progress.durChapterPos < book.durChapterPos)
                ) {
                    // 服务器没有进度或者进度比服务器快，上传现有进度
                    val snapshot = BookProgress(book)
                    launch(IO) {
                        if (!progressGuard.matches(session)) return@launch
                        AppWebDav.uploadBookProgress(snapshot) {
                            book.syncTime = System.currentTimeMillis()
                            if (progressGuard.matches(session)) uploadSuccessAction?.invoke()
                        }
                        book.update()
                    }
                } else if (progress.durChapterIndex > book.durChapterIndex ||
                    progress.durChapterPos > book.durChapterPos
                ) {
                    // 进度比服务器慢，执行传入动作
                    newProgressAction?.invoke(progress)
                } else {
                    syncSuccessAction?.invoke()
                }
            }
        }.start()
    }

    /**
     * 翻页心跳：只延长内存中的打开会话，不逐页写库（避免产生海量碎片会话）。
     * 会话在暂停/退出/换书/跨度过长时由 [ReadSessionRecorder] 统一落库。
     */
    fun upReadTime() = recordPageTime(book, { readStartTime = it }, record = ReadSessionRecorder::onReadTick)

    /** 阅读暂停或退出时落库，不额外产生心跳。 */
    fun flushReadTime() = flushPageTime()

    fun markReadStart() = recordPageTime(book, { readStartTime = it }, record = ReadSessionRecorder::onReadStart)

    fun upMsg(msg: String?) {
        if (ReadBook.msg != msg) {
            ReadBook.msg = msg
            callBack?.upContent()
        }
    }

    fun moveToNextPage(): Boolean {
        var hasNextPage = false
        curTextChapter?.let {
            val nextPagePos = it.getNextPageLength(durChapterPos)
            if (nextPagePos >= 0) {
                hasNextPage = true
                it.getPage(durPageIndex)?.removePageAloudSpan()
                durChapterPos = nextPagePos
                callBack?.cancelSelect()
                callBack?.upContent()
                saveRead(true)
            }
        }
        return hasNextPage
    }

    fun moveToPrevPage(): Boolean {
        var hasPrevPage = false
        curTextChapter?.let {
            val prevPagePos = it.getPrevPageLength(durChapterPos)
            if (prevPagePos >= 0) {
                hasPrevPage = true
                durChapterPos = prevPagePos
                callBack?.upContent()
                saveRead(true)
            }
        }
        return hasPrevPage
    }

    fun moveToNextChapter(upContent: Boolean, upContentInPlace: Boolean = true): Boolean {
        if (durChapterIndex < simulatedChapterSize - 1) {
            durChapterPos = 0
            durChapterIndex++
            clearExpiredChapterLoadingJob()
            prevTextChapter?.cancelLayout()
            prevTextChapter = curTextChapter
            curTextChapter = nextTextChapter
            nextTextChapter = null
            if (curTextChapter == null) {
                AppLog.putReaderDebug("moveToNextChapter-章节未加载,开始加载")
                if (upContentInPlace) callBack?.upContent()
                loadContent(durChapterIndex, upContent, resetPageOffset = false)
            } else if (upContent && upContentInPlace) {
                AppLog.putReaderDebug("moveToNextChapter-章节已加载,刷新视图")
                callBack?.upContent()
            }
            loadContent(durChapterIndex.plus(1), upContent, false)
            saveRead()
            callBack?.upMenuView()
            AppLog.putReaderDebug("moveToNextChapter-curPageChanged()")
            curPageChanged()
            return true
        } else {
            AppLog.putReaderDebug("跳转下一章失败,没有下一章")
            return false
        }
    }

    suspend fun moveToNextChapterAwait(
        upContent: Boolean,
        upContentInPlace: Boolean = true
    ): Boolean {
        if (durChapterIndex < simulatedChapterSize - 1) {
            durChapterPos = 0
            durChapterIndex++
            clearExpiredChapterLoadingJob()
            prevTextChapter?.cancelLayout()
            prevTextChapter = curTextChapter
            curTextChapter = nextTextChapter
            nextTextChapter = null
            if (curTextChapter == null) {
                AppLog.putReaderDebug("moveToNextChapter-章节未加载,开始加载")
                if (upContentInPlace) callBack?.upContentAwait()
                loadContentAwait(durChapterIndex, upContent, resetPageOffset = false)
            } else if (upContent && upContentInPlace) {
                AppLog.putReaderDebug("moveToNextChapter-章节已加载,刷新视图")
                callBack?.upContentAwait()
            }
            loadContent(durChapterIndex.plus(1), upContent, false)
            saveRead()
            callBack?.upMenuView()
            AppLog.putReaderDebug("moveToNextChapter-curPageChanged()")
            curPageChanged()
            return true
        } else {
            AppLog.putReaderDebug("跳转下一章失败,没有下一章")
            return false
        }
    }

    fun moveToPrevChapter(
        upContent: Boolean,
        toLast: Boolean = true,
        upContentInPlace: Boolean = true
    ): Boolean {
        if (durChapterIndex > 0) {
            durChapterPos = if (toLast) prevTextChapter?.lastReadLength ?: Int.MAX_VALUE else 0
            durChapterIndex--
            clearExpiredChapterLoadingJob()
            nextTextChapter?.cancelLayout()
            nextTextChapter = curTextChapter
            curTextChapter = prevTextChapter
            prevTextChapter = null
            if (curTextChapter == null) {
                if (upContentInPlace) callBack?.upContent()
                loadContent(durChapterIndex, upContent, resetPageOffset = false)
            } else if (upContent && upContentInPlace) {
                callBack?.upContent()
            }
            loadContent(durChapterIndex.minus(1), upContent, false)
            saveRead()
            callBack?.upMenuView()
            curPageChanged()
            return true
        } else {
            return false
        }
    }

    fun skipToPage(index: Int, success: (() -> Unit)? = null) {
        durChapterPos = curTextChapter?.getReadLength(index) ?: index
        callBack?.upContent {
            success?.invoke()
        }
        curPageChanged()
        saveRead(true)
    }

    fun setPageIndex(index: Int) {
        recycleRecorders(durPageIndex, index)
        durChapterPos = curTextChapter?.getReadLength(index) ?: index
        saveRead(true)
        curPageChanged(true)
    }

    fun recycleRecorders(beforeIndex: Int, afterIndex: Int) {
        if (!AppConfig.optimizeRender) {
            return
        }
        executor.execute {
            val textChapter = curTextChapter ?: return@execute
            if (afterIndex > beforeIndex) {
                textChapter.getPage(afterIndex - 2)?.recycleRecorders()
            }
            if (afterIndex < beforeIndex) {
                textChapter.getPage(afterIndex + 3)?.recycleRecorders()
            }
        }
    }

    fun openChapter(
        index: Int,
        durChapterPos: Int = 0,
        upContent: Boolean = true,
        fromReadAloudSync: Boolean = false,
        success: (() -> Unit)? = null
    ) {
        if (index < chapterSize) {
            if (!fromReadAloudSync && BaseReadAloudService.isActiveBook(book?.bookUrl)) {
                BaseReadAloudService.markPendingChapterSwitch(index)
            }
            suppressReadAloudRestartChapterIndex = if (fromReadAloudSync) index else null
            clearTextChapter()
            if (upContent) callBack?.upContent()
            durChapterIndex = index
            ReadBook.durChapterPos = durChapterPos
            saveRead()
            loadContent(resetPageOffset = true) {
                success?.invoke()
            }
        }
    }

    /**
     * 当前页面变化
     */
    private fun curPageChanged(pageChanged: Boolean = false) {
        callBack?.pageChanged()
        curTextChapter?.maybePrefetchNextPage(durPageIndex)
        curTextChapter?.let {
            //开了听书悬浮窗后，翻页应该只影响阅读界面，不能抢正在朗读的位置
            if (!AppConfig.readAloudFloatingUi && BaseReadAloudService.isActiveBook(book?.bookUrl) && it.isCompleted) {
                if (suppressReadAloudRestartChapterIndex == it.chapter.index) {
                    suppressReadAloudRestartChapterIndex = null
                } else {
                    readAloud(!BaseReadAloudService.pause)
                }
            }
        }
        upReadTime()
        preDownload()
    }

    private fun nextChapterUrl(book: Book, chapter: BookChapter): String? {
        if (chapter.index + 1 >= chapterSize) {
            return null
        }
        return appDb.bookChapterDao.getChapter(book.bookUrl, chapter.index + 1)?.url
    }

    /**
     * 朗读
     */
    fun readAloud(play: Boolean = true, startPos: Int = 0) {
        book ?: return
        val textChapter = curTextChapter ?: return
        if (textChapter.isCompleted) {
            ReadAloud.play(appCtx, play, startPos = startPos)
        }
    }

    /**
     * 当前页数
     */
    val durPageIndex: Int
        get() {
            return curTextChapter?.getPageIndexByCharIndex(durChapterPos) ?: durChapterPos
        }

    /**
     * 是否排版到了当前阅读位置
     */
    val isLayoutAvailable inline get() = durPageIndex >= 0

    val isScroll inline get() = pageAnim() == scrollPageAnim

    val contentLoadFinish get() = curTextChapter != null || msg != null

    /**
     * chapterOnDur: 0为当前页,1为下一页,-1为上一页
     */
    fun textChapter(chapterOnDur: Int = 0): TextChapter? {
        return when (chapterOnDur) {
            0 -> curTextChapter
            1 -> nextTextChapter
            -1 -> prevTextChapter
            else -> null
        }
    }

    /**
     * 加载当前章节和前后一章内容
     * @param resetPageOffset 滚动阅读是否重置滚动位置
     * @param forceReload 是否强制重新加载（忽略加载状态检查，用于高亮规则更新等场景）
     * @param success 当前章节加载完成回调
     */
    fun loadContent(
        resetPageOffset: Boolean,
        forceReload: Boolean = false,
        success: (() -> Unit)? = null
    ) {
        loadContent(durChapterIndex, resetPageOffset = resetPageOffset, forceReload = forceReload) {
            success?.invoke()
        }
        if (AppConfig.preDownloadNum > 0) {
            loadContent(durChapterIndex + 1, resetPageOffset = resetPageOffset, forceReload = forceReload)
        }
        if (AppConfig.backwardPreDownloadNum > 0) {
            loadContent(durChapterIndex - 1, resetPageOffset = resetPageOffset, forceReload = forceReload)
        }
    }

    fun loadOrUpContent(success: (() -> Unit)? = null) {
        if (curTextChapter == null) {
            loadContent(durChapterIndex) {
                success?.invoke()
            }
        } else {
            callBack?.upContent()
        }
        if (AppConfig.preDownloadNum > 0 && nextTextChapter == null) {
            loadContent(durChapterIndex + 1)
        }
        if (AppConfig.backwardPreDownloadNum > 0 && prevTextChapter == null) {
            loadContent(durChapterIndex - 1)
        }
    }

    /**
     * 加载章节内容
     * @param index 章节序号
     * @param upContent 是否更新视图
     * @param resetPageOffset 滚动阅读是否重置滚动位置
     * @param forceReload 是否强制重新加载（忽略加载状态检查）
     * @param success 加载完成回调
     */
    fun loadContent(
        index: Int,
        upContent: Boolean = true,
        resetPageOffset: Boolean = false,
        forceReload: Boolean = false,
        success: (() -> Unit)? = null
    ) {
        Coroutine.async(this) {
            val book = book!!
            val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, index)
                ?: return@async
            if (addLoading(index, forceReload)) {
                val cachedContent = BookHelp.getContent(book, chapter)
                cachedContent?.let {
                    contentLoadFinish(
                        book,
                        chapter,
                        it,
                        upContent,
                        resetPageOffset,
                        success = success
                    )
                } ?: let {
                    val bookSource = bookSource
                    if (bookSource != null && bookSource.nextPageLazyLoad) {
                        AppLog.putReaderDebug("懒加载: 走懒加载分支 章节${chapter.index}")
                        loadContentLazy(book, chapter, upContent, resetPageOffset, success)
                    } else {
                        download(
                            downloadScope,
                            chapter,
                            resetPageOffset
                        )
                    }
                }
            }
        }.onError {
            AppLog.put("加载正文出错\n${it.localizedMessage}", it)
            // 仅在当前阅读章节加载失败时向用户展示错误提示
            if (index == durChapterIndex) {
                upMsg("加载正文出错: ${it.localizedMessage}")
            }
        }
    }

    private fun loadContentLazy(
        book: Book,
        chapter: BookChapter,
        upContent: Boolean,
        resetPageOffset: Boolean,
        success: (() -> Unit)?
    ) {
        Coroutine.async(this) {
            val bookSource = bookSource!!
            val lazyCallback = createLazyContentCallback(book, chapter)
            val (content, lazyContent) = WebBook.getContentLazyAwait(
                scope = this@ReadBook,
                bookSource = bookSource,
                book = book,
                bookChapter = chapter,
                nextChapterUrl = nextChapterUrl(book, chapter),
                callback = lazyCallback
            )
            contentLoadFinishLazy(
                book = book,
                chapter = chapter,
                content = content,
                lazyContent = lazyContent,
                upContent = upContent,
                resetPageOffset = resetPageOffset
            )
            success?.invoke()
        }.onError {
            AppLog.put("加载正文出错\n${it.localizedMessage}", it)
            upMsg("加载正文出错: ${it.localizedMessage}")
        }
    }

    /** 续页只交给创建请求的排版对象，避免切章或同章重排后把旧响应追加到新正文。 */
    internal fun createLazyContentCallback(book: Book, chapter: BookChapter): LazyContentCallback {
        val bookUrl = book.bookUrl
        return object : LazyContentCallback {
            override fun onPageLoading(pageIndex: Int) {
                AppLog.putReaderDebug("懒加载: 章节${chapter.index} 第${pageIndex + 1}页 开始加载")
            }

            override fun onPageLoaded(manager: LazyContentManager, pageIndex: Int, content: String) {
                launch(Main) {
                    if (ReadBook.book?.bookUrl != bookUrl) return@launch
                    // 管理器才是本次加载的身份；重排可能复用同一个 BookChapter 实例。
                    val textChapter = when {
                        curTextChapter?.lazyContent === manager -> curTextChapter
                        prevTextChapter?.lazyContent === manager -> prevTextChapter
                        nextTextChapter?.lazyContent === manager -> nextTextChapter
                        else -> null
                    } ?: return@launch
                    val paragraphs = content.split("\n").filter { it.isNotBlank() }
                    textChapter.appendContent(paragraphs) { failure ->
                        if (failure == null) manager.onContentAppended(pageIndex)
                        this@ReadBook.launch(Main) completion@{
                            if (ReadBook.book?.bookUrl != bookUrl) return@completion
                            if (failure != null) {
                                textChapter.cancelLayout()
                                when {
                                    curTextChapter === textChapter -> {
                                        curTextChapter = null
                                        upMsg("正文续页排版失败: ${failure.localizedMessage}")
                                    }
                                    prevTextChapter === textChapter -> prevTextChapter = null
                                    nextTextChapter === textChapter -> nextTextChapter = null
                                }
                            } else if (curTextChapter === textChapter) {
                                callBack?.upContent(0, false)
                            }
                        }
                    }
                }
            }
        }
    }

    suspend fun loadContentAwait(
        index: Int,
        upContent: Boolean = true,
        resetPageOffset: Boolean = false,
        success: (() -> Unit)? = null
    ) = withContext(IO) {
        if (addLoading(index)) {
            try {
                val book = book!!
                val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, index)!!
                val bookSource = bookSource
                if (BookHelp.getContent(book, chapter) != null) {
                    val content = BookHelp.getContent(book, chapter)!!
                    contentLoadFinishAwait(book, chapter, content, upContent, resetPageOffset)
                } else if (bookSource != null && bookSource.nextPageLazyLoad) {
                    val lazyCallback = createLazyContentCallback(book, chapter)
                    val (content, lazyContent) = WebBook.getContentLazyAwait(
                        scope = this@ReadBook,
                        bookSource = bookSource,
                        book = book,
                        bookChapter = chapter,
                        nextChapterUrl = nextChapterUrl(book, chapter),
                        callback = lazyCallback
                    )
                    contentLoadFinishLazy(book, chapter, content, lazyContent, upContent, resetPageOffset)
                } else {
                    val content = downloadAwait(chapter)
                    contentLoadFinishAwait(book, chapter, content, upContent, resetPageOffset)
                }
                success?.invoke()
            } catch (e: Exception) {
                AppLog.put("加载正文出错\n${e.localizedMessage}")
            } finally {
                removeLoading(index)
            }
        }
    }

    /**
     * 下载正文
     */
    private suspend fun downloadIndex(index: Int) {
        if (index < 0) return
        if (index > chapterSize - 1) {
            upToc()
            return
        }
        val book = book ?: return
        val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, index) ?: return
        if (BookHelp.hasContent(book, chapter)) {
            downloadedChapters.add(chapter.index)
        } else {
            delay(ReadConstants.PRE_DOWNLOAD_DELAY_MS)
            if (addLoading(index)) {
                download(downloadScope, chapter, false, preDownloadSemaphore)
            }
        }
    }

    /**
     * 下载正文
     */
    private fun download(
        scope: CoroutineScope,
        chapter: BookChapter,
        resetPageOffset: Boolean,
        semaphore: Semaphore? = null,
        success: (() -> Unit)? = null
    ) {
        val book = book ?: return removeLoading(chapter.index)
        val bookSource = bookSource
        if (bookSource != null) {
            CacheBook.getOrCreate(bookSource, book).download(scope, chapter, semaphore)
        } else {
            val msg = if (book.isLocal) "无内容" else "没有书源"
            contentLoadFinish(
                book,
                chapter,
                "加载正文失败\n$msg",
                resetPageOffset = resetPageOffset,
                success = success
            )
        }
    }

    private suspend fun downloadAwait(chapter: BookChapter): String {
        val book = book!!
        val bookSource = bookSource
        if (bookSource != null) {
            return CacheBook.getOrCreate(bookSource, book).downloadAwait(chapter)
        } else {
            val msg = if (book.isLocal) "无内容" else "没有书源"
            return "加载正文失败\n$msg"
        }
    }

    @Synchronized
    private fun addLoading(index: Int, forceReload: Boolean = false): Boolean {
        if (!forceReload && loadingChapters.contains(index)) return false
        loadingChapters.add(index)
        return true
    }

    @Synchronized
    fun removeLoading(index: Int) {
        loadingChapters.remove(index)
    }

    /** 临时开关只影响本次阅读，保留本书独立选择。 */
    internal fun hideReviewCardsForSession(hidden: Boolean): Boolean {
        val current = book ?: return false
        if (ReaderCardScope.active.isHidden(current.bookUrl) != hidden) {
            ReaderCardScope.active.setHidden(current.bookUrl, hidden)
            reloadReviewCards()
        }
        return true
    }

    /** 确认弹窗时校验目标书，避免将旧选择写给新打开的书。 */
    internal fun setBookReviewCardTypes(bookUrl: String, types: Set<String>?) {
        val current = book?.takeIf { it.bookUrl == bookUrl } ?: return
        if (current.readConfig?.reviewCardTypes == types) return
        current.readConfig = current.config.copy(reviewCardTypes = types?.toSet())
        saveRead(pageChanged = true)
        if (!ReaderCardScope.active.isHidden(bookUrl)) reloadReviewCards()
    }

    /** 主动丢弃未启用预加载方向的旧页，同时保留章节定位和滚动偏移。 */
    private fun reloadReviewCards() {
        invalidateReviewCardLayout()
        loadContent(resetPageOffset = false, forceReload = true)
    }

    private fun invalidateReviewCardLayout() {
        val current = book ?: return
        val index = durChapterIndex
        val position = durChapterPos
        // 连续切换时上一轮可能还没排到当前位置，此时沿用首次捕获的正文锚点。
        val anchor = cardAnchor?.takeIf {
            it.bookUrl == current.bookUrl && it.chapter == index && it.position == position
        } ?: curTextChapter?.takeIf {
            it.chapter.index == index && position in 1 until Int.MAX_VALUE
        }?.let { chapter ->
            val ranges = (0 until chapter.pageSize).asSequence().mapNotNull(chapter::getPage)
                .takeWhile { it.chapterPosition <= position }
                .flatMap(ReaderCardPosition::ranges)
            CardAnchor(current.bookUrl, index, position, ReaderCardPosition.toBody(position, ranges))
        }
        clearTextChapter()
        cardAnchor = anchor
    }

    /** 新快照使本章的所有旧结果失效，包括 await 和懒加载路径的结果。 */
    private fun beginReviewCardLayout(chapter: BookChapter): Any = Any().also {
        reviewCardLayouts[chapter.index] = it
    }

    private suspend fun checkReviewCardLayout(ticket: Any, targetBook: Book, chapter: BookChapter) {
        currentCoroutineContext().ensureActive()
        if (reviewCardLayouts[chapter.index] !== ticket || book !== targetBook ||
            chapter.index !in durChapterIndex - 1..durChapterIndex + 1) {
            throw CancellationException("review_card_layout_superseded")
        }
    }

    /** 读取缓存后补充内存中的排版快照，不回写缓存章节或书源。 */
    private suspend fun loadReviewCards(
        book: Book,
        chapter: BookChapter,
        body: String,
        contents: io.legado.app.help.book.BookContent,
        ticket: Any,
    ): io.legado.app.help.book.BookContent = withContext(IO) {
        checkReviewCardLayout(ticket, book, chapter)
        val settings = ReaderCardScope.active.resolve(book)
        val snapshot = ReaderReviewCards.snapshot(contents.textList)
        val source = bookSource?.takeIf { it.bookSourceUrl == book.origin }
        if (settings.showTypes.isEmpty() || source == null || book.isLocal) {
            return@withContext contents.copy(textList = snapshot.merge(snapshot.existing, settings.showTypes))
        }
        val rules = CardReviewRuleMapper.fromEntity(source.ruleReview?.cardRules)
        val bookUrl = book.bookUrl
        val origin = book.origin
        val chapterUrl = chapter.url
        val chapterBase = chapter.baseUrl
        val sourceRevision = CardReviewGatewayFactory.sourceRevisionFingerprint(source)
        val expected = CardReviewGatewayFactory.sourceAuthFingerprint(source, bookUrl, chapterUrl)
        val identity = listOf(origin, bookUrl, chapterUrl, chapter.index, chapterBase,
            rules, settings.revision, settings.showTypes, expected).toString()
        suspend fun validateLayout() {
            checkReviewCardLayout(ticket, book, chapter)
            if (bookSource !== source || book.bookUrl != bookUrl || book.origin != origin ||
                chapter.url != chapterUrl || chapter.baseUrl != chapterBase ||
                CardReviewRuleMapper.fromEntity(source.ruleReview?.cardRules) != rules ||
                ReaderCardScope.active.resolve(book) != settings ||
                CardReviewGatewayFactory.sourceRevisionFingerprint(source) != sourceRevision) {
                throw CancellationException("review_card_context_changed")
            }
        }
        val textList = snapshot.mergeLoaded(settings.showTypes, ::validateLayout) {
            val response = ReviewCardResponseCapture.lookup(source, book, chapter, body, expected)
            val result = CardReviewGatewayFactory.create(source, book, chapter,
                requestTimeoutMillis = ReaderReviewCards.OPTIONAL_REQUEST_TIMEOUT_MILLIS).load(
                ReviewCardRequest(identity, response?.body.orEmpty(),
                    response?.baseUrl ?: chapterBase.ifBlank { chapterUrl },
                    snapshot.paragraphCount, rules, snapshot.existing, settings.showTypes,
                    responseAvailable = response != null)
            )
            validateLayout()
            if (result.identity != identity) throw CancellationException("review_card_context_changed")
            if (result.contextFingerprint != expected ||
                CardReviewGatewayFactory.sourceAuthFingerprint(source, bookUrl, chapterUrl) != expected) {
                throw io.legado.app.data.repository.ReviewCardContextChangedException()
            }
            NativeReviewCardDiagnostics.publish(
                NativeReviewCardDiagnostics.Key(origin, bookUrl, chapterUrl, chapter.index, expected), result)
            result
        }
        contents.copy(textList = textList)
    }

    /** 排版任务必须沿用入口的 Scope，普通加载的取消才能继续约束子排版任务。 */
    private suspend fun prepareTextChapter(
        scope: CoroutineScope,
        book: Book,
        chapter: BookChapter,
        content: String,
        reviewTicket: Any,
    ): TextChapter {
        val contentProcessor = ContentProcessor.get(book.name, book.origin)
        val displayTitle = chapter.getDisplayTitle(
            contentProcessor.getTitleReplaceRules(),
            book.getUseReplaceRule(),
            replaceBook = book.toReplaceBook()
        )
        val contents = contentProcessor
            .getContent(book, chapter, content, includeTitle = false)
        val reviewCards = loadReviewCards(book, chapter, content, contents, reviewTicket)
        checkReviewCardLayout(reviewTicket, book, chapter)
        return chapterLayout.createChapter(
            scope, book, chapter, displayTitle, reviewCards, simulatedChapterSize,
        )
    }

    /** 入口决定是否持锁；此处保留各方向的发布时序和完整通道消费。 */
    private suspend fun publishTextChapter(
        book: Book,
        chapter: BookChapter,
        textChapter: TextChapter,
        reviewTicket: Any,
        offset: Int,
        upContent: Boolean,
        resetPageOffset: Boolean,
    ) {
        when (offset) {
            0 -> {
                withContext(Main) {
                    checkReviewCardLayout(reviewTicket, book, chapter)
                    curTextChapter?.cancelLayout()
                    curTextChapter = textChapter
                }
                callBack?.upMenuView()
                var available = false
                val anchor = cardAnchor?.takeIf {
                    it.bookUrl == book.bookUrl && it.chapter == chapter.index && it.position == durChapterPos
                }
                var target = anchor?.body ?: 0
                suspend fun restoreAnchor(position: Int) {
                    if (anchor == null || cardAnchor !== anchor) return
                    withContext(Main) {
                        checkReviewCardLayout(reviewTicket, book, chapter)
                        if (cardAnchor === anchor) {
                            if (anchor.chapter == durChapterIndex && anchor.position == durChapterPos) {
                                durChapterPos = position
                            }
                            cardAnchor = null
                        }
                    }
                }
                for (page in textChapter.layoutChannel) {
                    val index = page.index
                    if (anchor != null && cardAnchor === anchor && durChapterPos == anchor.position) {
                        target = ReaderCardPosition.toLayout(target, ReaderCardPosition.ranges(page))
                        if (!page.containPos(target)) {
                            callBack?.onLayoutPageCompleted(index, page)
                            continue
                        }
                        restoreAnchor(target)
                    }
                    if (!available && page.containPos(durChapterPos)) {
                        if (upContent) {
                            callBack?.upContent(offset, resetPageOffset)
                        }
                        available = true
                    }
                    if (upContent && isScroll) {
                        if (max(index - ReadConstants.SCROLL_PAGE_UPDATE_THRESHOLD, 0) < durPageIndex) {
                            callBack?.upContent(offset, false)
                        }
                    }
                    callBack?.onLayoutPageCompleted(index, page)
                }
                // 停在章末卡片上时，隐藏后锚点可能恰好越过最后一页。
                if (anchor != null && cardAnchor === anchor) {
                    val last = textChapter.lastPage
                    restoreAnchor(if (last == null) 0 else last.chapterPosition + last.charSize - 1)
                }
                if (upContent) callBack?.upContent(offset, !available && resetPageOffset)
                curPageChanged()
                callBack?.contentLoadFinish()
            }

            -1 -> {
                withContext(Main) {
                    checkReviewCardLayout(reviewTicket, book, chapter)
                    prevTextChapter?.cancelLayout()
                    prevTextChapter = textChapter
                }
                textChapter.layoutChannel.receiveAsFlow().collect()
                if (upContent) callBack?.upContent(offset, resetPageOffset)
            }

            1 -> {
                withContext(Main) {
                    checkReviewCardLayout(reviewTicket, book, chapter)
                    nextTextChapter?.cancelLayout()
                    nextTextChapter = textChapter
                }
                for (page in textChapter.layoutChannel) {
                    if (page.index > 1) {
                        continue
                    }
                    if (upContent) callBack?.upContent(offset, resetPageOffset)
                }
            }
        }
    }

    fun contentLoadFinish(
        book: Book,
        chapter: BookChapter,
        content: String,
        upContent: Boolean = true,
        resetPageOffset: Boolean,
        canceled: Boolean = false,
        success: (() -> Unit)? = null
    ) {
        removeLoading(chapter.index)
        if (canceled || chapter.index !in durChapterIndex - 1..durChapterIndex + 1) {
            return
        }
        val reviewTicket = beginReviewCardLayout(chapter)
        chapterLoadingJobs[chapter.index]?.cancel()
        val job = Coroutine.async(this, start = CoroutineStart.LAZY) {
            val textChapter = prepareTextChapter(this, book, chapter, content, reviewTicket)
            when (val offset = chapter.index - durChapterIndex) {
                0 -> curChapterLoadingLock.withLock {
                    publishTextChapter(book, chapter, textChapter, reviewTicket, offset, upContent, resetPageOffset)
                }

                -1 -> prevChapterLoadingLock.withLock {
                    publishTextChapter(book, chapter, textChapter, reviewTicket, offset, upContent, resetPageOffset)
                }

                1 -> nextChapterLoadingLock.withLock {
                    publishTextChapter(book, chapter, textChapter, reviewTicket, offset, upContent, resetPageOffset)
                }
            }

            return@async
        }.onError {
            if (it is CancellationException) {
                return@onError
            }
            AppLog.put("ChapterProvider ERROR", it)
            appCtx.toastOnUi("ChapterProvider ERROR:\n${it.stackTraceStr}")
        }.onSuccess {
            success?.invoke()
        }
        chapterLoadingJobs[chapter.index] = job
        job.start()
    }

    suspend fun contentLoadFinishAwait(
        book: Book,
        chapter: BookChapter,
        content: String,
        upContent: Boolean = true,
        resetPageOffset: Boolean
    ) {
        removeLoading(chapter.index)
        if (chapter.index !in durChapterIndex - 1..durChapterIndex + 1) {
            return
        }
        val reviewTicket = beginReviewCardLayout(chapter)
        kotlin.runCatching {
            val textChapter = prepareTextChapter(this@ReadBook, book, chapter, content, reviewTicket)
            publishTextChapter(
                book, chapter, textChapter, reviewTicket, chapter.index - durChapterIndex,
                upContent, resetPageOffset,
            )
        }.onFailure {
            if (it is CancellationException) {
                return@onFailure
            }
            AppLog.put("ChapterProvider ERROR", it)
            appCtx.toastOnUi("ChapterProvider ERROR:\n${it.stackTraceStr}")
        }
    }

    suspend fun contentLoadFinishLazy(
        book: Book,
        chapter: BookChapter,
        content: String,
        lazyContent: LazyContentManager?,
        upContent: Boolean = true,
        resetPageOffset: Boolean = true
    ) {
        removeLoading(chapter.index)
        if (chapter.index !in durChapterIndex - 1..durChapterIndex + 1) {
            return
        }
        val reviewTicket = beginReviewCardLayout(chapter)
        try {
            val textChapter = prepareTextChapter(this, book, chapter, content, reviewTicket)
            if (lazyContent != null) {
                textChapter.lazyContent = lazyContent
                textChapter.useLazyLoading = true
                AppLog.putReaderDebug("懒加载: 已设置 lazyContent 到 TextChapter, 章节${chapter.index}")
            }
            publishTextChapter(
                book, chapter, textChapter, reviewTicket, chapter.index - durChapterIndex,
                upContent, resetPageOffset,
            )
        } catch (e: CancellationException) {
            return
        } catch (e: Exception) {
            AppLog.put("ChapterProvider ERROR", e)
            appCtx.toastOnUi("ChapterProvider ERROR:\n${e.stackTraceStr}")
        }
    }

    /**
     * 预下载时，章节已完，更新目录
     */
    @Synchronized
    fun upToc() {
        val bookSource = bookSource ?: return
        val activeBook = book ?: return
        if (!activeBook.canUpdate) return
        if (chapterSize - durChapterIndex - 1 >= ReadConstants.TOC_UPDATE_REMAINING_THRESHOLD) return
        val request = tocRefresh.begin(activeBook) ?: return
        val oldBook = request.previous
        val parsed = request.parsed
        WebBook.getChapterList(this, bookSource, parsed).onSuccess(IO) { cList ->
            ensureActive()
            if (synchronized(progressGuard) { request.isCurrent(ReadBook.book) && cList.size > chapterSize }) {
                if (!appDb.bookChapterDao.refreshForBook(
                    book = parsed,
                    chapters = cList,
                    oldBookUrl = oldBook.bookUrl,
                    previous = oldBook,
                )) return@onSuccess
                if (oldBook.bookUrl != parsed.bookUrl) {
                    BookHelp.updateCacheFolder(oldBook, parsed)
                }
                ensureActive()
                synchronized(progressGuard) {
                    if (!request.isCurrent(ReadBook.book)) return@onSuccess
                    onChapterListUpdated(parsed, false)
                    if (ReadBook.book === parsed && nextTextChapter == null) loadContent(durChapterIndex + 1)
                }
            }
        }
    }

    /** 尺寸更新后的会话缓存与重排通知统一由阅读协调层负责。 */
    fun upViewSize(width: Int, height: Int) {
        if (!chapterLayout.upViewSize(width, height, pageAnim())) return
        clearAdjacentTextChapters()
        postEvent(EventBus.UP_CONFIG, arrayListOf(5))
    }

    fun pageAnim(): Int {
        return book?.getPageAnim() ?: ReadBookConfig.pageAnim
    }

    fun setCharset(charset: String) {
        book?.let {
            it.charset = charset
            callBack?.loadChapterList(it)
        }
        saveRead()
    }

    fun saveRead(pageChanged: Boolean = false) {
        val book = book ?: return
        executor.execute {
            kotlin.runCatching {
                book.lastCheckCount = 0
                val durTime = System.currentTimeMillis()
                book.durChapterTime = durTime
                val chapterChanged = book.durChapterIndex != durChapterIndex
                book.durChapterIndex = durChapterIndex
                book.durChapterPos = durChapterPos
                if (!pageChanged || chapterChanged) {
                    appDb.bookChapterDao.getChapter(book.bookUrl, durChapterIndex)?.let {
                        book.durChapterTitle = it.getDisplayTitle(
                            ContentProcessor.get(book.name, book.origin).getTitleReplaceRules(),
                            book.getUseReplaceRule(),
                            replaceBook = book.toReplaceBook()
                        )
                        SourceCallBack.callBackBook(SourceCallBack.SAVE_READ, bookSource, book, it, durTime.toString())
                    }
                }
                book.update()
            }.onFailure {
                AppLog.put("保存书籍阅读进度信息出错\n$it", it)
            }
        }
    }

    /**
     * 预下载
     */
    private fun preDownload() {
        if (book?.isLocal == true) return
        executor.execute {
            if (AppConfig.preDownloadNum < 2) {
                upToc()
                return@execute
            }
            preDownloadTask?.cancel()
            preDownloadTask = launch(IO) {
                //预下载当前章节前后2章，避免用户切换章节时，需要等待下载完成
                launch {
                    val maxChapterIndex =
                        min(durChapterIndex + AppConfig.preDownloadNum, chapterSize)
                    for (i in durChapterIndex.plus(2)..maxChapterIndex) {
                        if (downloadedChapters.contains(i)) continue
                        if ((downloadFailChapters[i] ?: 0) >= ReadConstants.MAX_DOWNLOAD_FAIL_COUNT) continue
                        downloadIndex(i)
                    }
                }
                launch {
                    val minChapterIndex = durChapterIndex - min(AppConfig.backwardPreDownloadNum, AppConfig.preDownloadNum)
                    for (i in durChapterIndex.minus(2) downTo minChapterIndex) {
                        if (downloadedChapters.contains(i)) continue
                        if ((downloadFailChapters[i] ?: 0) >= ReadConstants.MAX_DOWNLOAD_FAIL_COUNT) continue
                        downloadIndex(i)
                    }
                }
            }
        }
    }
    //取消预下载任务
    fun cancelPreDownloadTask() {
        prevTextChapter?.cancelPendingLazyLoad()
        curTextChapter?.cancelPendingLazyLoad()
        nextTextChapter?.cancelPendingLazyLoad()
        if (contentLoadFinish) {
            preDownloadTask?.cancel()
            downloadScope.coroutineContext.cancelChildren()
        }
    }

    /**
     * 目录更新回调
     *
     * @param newBook 更新后的书籍对象
     * @param loadContent 是否重新加载正文内容
     * @param isIncremental 是否为增量更新（渐进加载中间过程）。
     *   增量更新时只刷新目录视图，不重新加载正文，避免打断用户阅读
     */
    fun onChapterListUpdated(newBook: Book, loadContent: Boolean = true, isIncremental: Boolean = false) {
        if (newBook.isSameNameAuthor(book)) {
            book = newBook
            chapterSize = newBook.totalChapterNum
            simulatedChapterSize = newBook.simulatedTotalChapterNum()
            if (!isIncremental && simulatedChapterSize > 0 && durChapterIndex > simulatedChapterSize - 1) {
                durChapterIndex = simulatedChapterSize - 1
            }
            callBack?.upMenuView()
            if (callBack == null) {
                clearTextChapter()
            } else if (!isIncremental && loadContent) {
                loadContent(true)
            }
        }
    }
    //清除过期的章节加载任务
    private fun clearExpiredChapterLoadingJob(clearAll: Boolean = false) {
        val iterator = chapterLoadingJobs.iterator()
        while (iterator.hasNext()) {
            val (index, job) = iterator.next()
            if (clearAll || index !in durChapterIndex - 1..durChapterIndex + 1) {
                job.cancel()
                iterator.remove()
            }
        }
    }

    /**
     * 注册回调
     */
    fun register(cb: CallBack) {
        progressGuard.invalidate()
        if (callBack != null && callBack !== cb && ReaderCardScope.active.clear()) {
            invalidateReviewCardLayout()
        }
        callBack?.notifyBookChanged()
        callBack = cb
    }

    /**
     * 取消注册回调
     */
    fun unregister(cb: CallBack, changingConfigurations: Boolean = false) {
        if (callBack === cb) {
            progressGuard.invalidate()
            callBack = null
            // 同书再次打开会复用已完成的章节，退出时不能留下临时隐藏的排版。
            if (!changingConfigurations && ReaderCardScope.active.clear()) invalidateReviewCardLayout()
        }
        releaseAndCancel()
    }
    /** 宿主即将取消全部任务，未确认的续排可能已修改末页，不能作为完整章节保留。 */
    internal fun discardPendingLazyLayouts() {
        if (prevTextChapter?.cancelPendingLazyLoad() == true) {
            prevTextChapter?.cancelLayout()
            prevTextChapter = null
        }
        if (curTextChapter?.cancelPendingLazyLoad() == true) {
            curTextChapter?.cancelLayout()
            curTextChapter = null
        }
        if (nextTextChapter?.cancelPendingLazyLoad() == true) {
            nextTextChapter?.cancelLayout()
            nextTextChapter = null
        }
    }

    //释放资源并取消所有任务
    private fun releaseAndCancel() {
        msg = null
        discardPendingLazyLayouts()
        preDownloadTask?.cancel()
        downloadScope.coroutineContext.cancelChildren()
        coroutineContext.cancelChildren()
        ImageProvider.clear()
        clearExpiredChapterLoadingJob(true)
        if (!CacheBookService.isRun) {
            CacheBook.close()
        }
    }
    //回调接口
    interface CallBack : LayoutProgressListener {
        fun upMenuView()

        fun loadChapterList(book: Book)

        fun upContent(
            relativePosition: Int = 0,
            resetPageOffset: Boolean = true,
            success: (() -> Unit)? = null
        )

        suspend fun upContentAwait(
            relativePosition: Int = 0,
            resetPageOffset: Boolean = true,
            success: (() -> Unit)? = null
        )

        fun pageChanged()

        fun contentLoadFinish()

        fun upPageAnim(upRecorder: Boolean = false)

        fun notifyBookChanged()

        fun sureNewProgress(progress: BookProgress)

        fun cancelSelect()
    }

}
