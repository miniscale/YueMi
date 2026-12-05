package io.legado.app.model.webBook

import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.help.book.isAudio
import io.legado.app.help.book.isVideo
import io.legado.app.help.config.AppConfig
import io.legado.app.utils.HtmlFormatter
import io.legado.app.model.ReaderVideoParser
import io.legado.app.model.analyzeRule.AnalyzeRule
import io.legado.app.model.analyzeRule.AnalyzeRule.Companion.setToastRuleType
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.utils.NetworkUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class PageContent(
    val content: String,
    val nextUrl: String?,
)

interface LazyContentCallback {
    fun onPageLoading(pageIndex: Int) {}
    fun onPageLoaded(manager: LazyContentManager, pageIndex: Int, content: String)
}

/**
 * 按章节管理正文续页，预取任务随宿主阅读作用域取消。
 *
 * 暂停阅读可用 [cancelPrefetch] 保留已加载页；章节丢弃时用 [cancel] 终止后续请求并释放缓冲。
 */
class LazyContentManager(
    private val scope: CoroutineScope,
    private val bookSource: BookSource,
    private val book: Book,
    private val bookChapter: BookChapter,
    private val baseUrl: String,
    private val redirectUrl: String,
    private val initialBody: String,
    private val nextChapterUrl: String?,
    private val nextContentUrlRule: String,
    private val contentRule: String,
    private val webJs: String?,
    private val callback: LazyContentCallback? = null,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    val pages = ConcurrentHashMap<Int, PageContent>()
    private val loadingPages = ConcurrentHashMap<Int, AtomicBoolean>()

    val totalPages: AtomicInteger = AtomicInteger(-1)

    private var prefetchJob: Job? = null
    private val isCancelled = AtomicBoolean(false)

    val contentChannel = Channel<PageContent>(Channel.UNLIMITED)

    val isCompleted: AtomicBoolean = AtomicBoolean(false)

    private val lock = Any()
    private var appendedPageIndex = 0

    /** 已下载但尚未完整续排的页，不能在宿主取消后当作稳定正文保留。 */
    fun hasPendingContent(): Boolean = synchronized(lock) {
        callback != null && pages.keys.any { it > appendedPageIndex }
    }

    /** 只确认顺序完成的续排，迟到或重复确认不能越过尚未排版的分页。 */
    fun onContentAppended(pageIndex: Int) = synchronized(lock) {
        if (pageIndex == appendedPageIndex + 1 && pages.containsKey(pageIndex)) {
            appendedPageIndex = pageIndex
        }
    }

    fun getPage(index: Int): PageContent? = pages[index]

    fun isPageLoaded(index: Int): Boolean = pages.containsKey(index)

    fun isPageLoading(index: Int): Boolean = loadingPages[index]?.get() == true

    fun isAnyPageLoading(): Boolean = loadingPages.values.any { it.get() }

    /** 与取消清空缓冲共用锁取得分页快照，拼接与文件写入均不占用该锁。 */
    fun getAllLoadedContent(): String {
        val loadedPages = synchronized(lock) {
            pages.keys.sorted().mapNotNull { pages[it] }
        }
        return loadedPages.joinToString("\n") { it.content }
    }

    fun getNextPageToLoad(): Int {
        synchronized(lock) {
            if (isCancelled.get() || !scope.isActive || isCompleted.get() || hasPendingContent()) {
                return -1
            }
            val maxLoadedIndex = if (pages.isEmpty()) -1 else pages.keys.max()
            val nextIdx = maxLoadedIndex + 1
            if (isPageLoaded(nextIdx) || isPageLoading(nextIdx)) return -1
            return nextIdx
        }
    }

    suspend fun loadInitialPage(): PageContent {
        val analyzeRule = AnalyzeRule(book, bookSource)
        analyzeRule.setContent(initialBody, baseUrl)
        analyzeRule.setRedirectUrl(redirectUrl)
        analyzeRule.setToastRuleType("CONTENT")

        val content = analyzeRule.getString(contentRule, unescape = false)
        val nextUrl = if (nextContentUrlRule.isNotBlank()) {
            analyzeRule.getStringList(nextContentUrlRule, isUrl = true)?.firstOrNull()
        } else {
            null
        }

        val pageContent = PageContent(content, nextUrl)
        val context = currentCoroutineContext()
        synchronized(lock) {
            context.ensureActive()
            if (isCancelled.get() || !scope.isActive) throw CancellationException("章节已取消")
            pages[0] = pageContent
            contentChannel.trySend(pageContent)
        }
        return pageContent
    }

    fun prefetchNextPage(): Boolean = synchronized(lock) {
        val nextIdx = getNextPageToLoad()
        if (nextIdx < 0 || prefetchJob?.isCompleted == false) return false
        val loading = AtomicBoolean(true)
        loadingPages[nextIdx] = loading

        val job = scope.launch(dispatcher, start = CoroutineStart.LAZY) {
            try {
                ensureActive()
                AppLog.put("懒加载: 开始预加载第${nextIdx + 1}页")
                callback?.onPageLoading(nextIdx)
                val currentIdx = nextIdx - 1
                val currentPage = pages[currentIdx] ?: return@launch
                val nextUrl = currentPage.nextUrl

                if (nextUrl.isNullOrBlank()) {
                    AppLog.put("懒加载: 无下一页URL，标记完成")
                    synchronized(lock) {
                        ensureActive()
                        if (isCancelled.get()) return@launch
                        totalPages.set(currentIdx + 1)
                        isCompleted.set(true)
                    }
                    saveToCache()
                    return@launch
                }

                if (!nextChapterUrl.isNullOrEmpty() &&
                    NetworkUtils.getAbsoluteURL(redirectUrl, nextUrl) ==
                    NetworkUtils.getAbsoluteURL(redirectUrl, nextChapterUrl)
                ) {
                    AppLog.put("懒加载: 下一页URL等于下一章URL，标记完成")
                    synchronized(lock) {
                        ensureActive()
                        if (isCancelled.get()) return@launch
                        totalPages.set(currentIdx + 1)
                        isCompleted.set(true)
                    }
                    saveToCache()
                    return@launch
                }

                ensureActive()

                AppLog.put("懒加载: 请求第${nextIdx + 1}页 URL: $nextUrl")
                val analyzeUrl = AnalyzeUrl(
                    mUrl = nextUrl,
                    source = bookSource,
                    ruleData = book,
                    coroutineContext = kotlin.coroutines.coroutineContext,
                )
                val res = analyzeUrl.getStrResponseAwait(jsStr = webJs)
                ensureActive()

                res.body?.let { body ->
                    val analyzeRule = AnalyzeRule(book, bookSource)
                    analyzeRule.setContent(body, nextUrl)
                    val rUrl = analyzeRule.setRedirectUrl(res.url)
                    analyzeRule.setToastRuleType("CONTENT")

                    var content = analyzeRule.getString(contentRule, unescape = false)

                    if (!book.isAudio && !book.isVideo) {
                        val useHtmlMap = mutableMapOf<String, String>()
                        if (AppConfig.adaptSpecialStyle) {
                            content = AppPattern.useHtmlRegex.replace(content) { matchResult ->
                                val placeholder = "{usehtml_${useHtmlMap.size}}"
                                useHtmlMap[placeholder] = ReaderVideoParser.normalizeHtml(matchResult.value, rUrl?.toString())
                                placeholder
                            }
                        }
                        // 保留空行：网页正文的连续换行在这里决定留不留（关闭该开关时会被压平）
                        content = HtmlFormatter.formatKeepImg(content, rUrl, AppConfig.keepBlankLine)
                        if (content.indexOf('&') > -1) {
                            content = HtmlFormatter.unescapeHtmlKeepVideo(content)
                        }
                        useHtmlMap.forEach { (placeholder, originalContent) ->
                            content = content.replace(placeholder, originalContent)
                        }
                    }

                    val nextNextUrl = if (nextContentUrlRule.isNotBlank()) {
                        analyzeRule.getStringList(nextContentUrlRule, isUrl = true)?.firstOrNull()
                    } else {
                        null
                    }

                    // 与取消共用锁，避免清空后重新发布，也避免发布与回调之间被取消而漏交续页。
                    synchronized(lock) {
                        ensureActive()
                        if (isCancelled.get()) return@launch
                        val pageContent = PageContent(content, nextNextUrl)
                        pages[nextIdx] = pageContent
                        contentChannel.trySend(pageContent)
                        callback?.onPageLoaded(this@LazyContentManager, nextIdx, content)
                    }
                    AppLog.put("懒加载: 第${nextIdx + 1}页加载成功，内容长度=${content.length}")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.put("懒加载: 预加载失败: ${e.localizedMessage}", e)
            }
        }
        prefetchJob = job
        // 即使排队中的任务尚未执行就被取消，也必须释放本次加载标记。
        job.invokeOnCompletion { loading.set(false) }
        job.start()
        true
    }

    suspend fun loadPage(index: Int): PageContent? {
        val context = currentCoroutineContext()
        context.ensureActive()
        if (index < 0 || isCancelled.get() || !scope.isActive) return null

        pages[index]?.let { return it }

        while (isPageLoading(index)) {
            kotlinx.coroutines.delay(50)
        }

        pages[index]?.let { return it }

        if (index == 0) {
            return loadInitialPage()
        }

        val loading = AtomicBoolean(true)
        loadingPages[index] = loading

        return try {
            var prevPage = pages[index - 1]
            if (prevPage == null) {
                prevPage = loadPage(index - 1) ?: return null
            }

            val nextUrl = prevPage.nextUrl
            if (nextUrl.isNullOrBlank()) {
                isCompleted.set(true)
                saveToCache()
                totalPages.set(index)
                return null
            }

            if (!nextChapterUrl.isNullOrEmpty() &&
                NetworkUtils.getAbsoluteURL(redirectUrl, nextUrl) ==
                NetworkUtils.getAbsoluteURL(redirectUrl, nextChapterUrl)
            ) {
                isCompleted.set(true)
                saveToCache()
                totalPages.set(index)
                return null
            }

            val analyzeUrl = AnalyzeUrl(
                mUrl = nextUrl,
                source = bookSource,
                ruleData = book,
                coroutineContext = kotlin.coroutines.coroutineContext,
            )
            val res = analyzeUrl.getStrResponseAwait(jsStr = webJs)

            res.body?.let { body ->
                val analyzeRule = AnalyzeRule(book, bookSource)
                analyzeRule.setContent(body, nextUrl)
                analyzeRule.setRedirectUrl(res.url)
                analyzeRule.setToastRuleType("CONTENT")

                val content = analyzeRule.getString(contentRule, unescape = false)
                val nextNextUrl = if (nextContentUrlRule.isNotBlank()) {
                    analyzeRule.getStringList(nextContentUrlRule, isUrl = true)?.firstOrNull()
                } else {
                    null
                }

                val pageContent = PageContent(content, nextNextUrl)
                synchronized(lock) {
                    context.ensureActive()
                    if (isCancelled.get() || !scope.isActive) return null
                    pages[index] = pageContent
                    contentChannel.trySend(pageContent)
                }
                pageContent
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.put("加载第${index}页失败: ${e.localizedMessage}", e)
            null
        } finally {
            loading.set(false)
        }
    }

    /** 暂停预取但保留已加载页，恢复阅读后允许重试。 */
    fun cancelPrefetch() = synchronized(lock) {
        prefetchJob?.cancel()
        prefetchJob = null
    }

    /** 章节已丢弃，不再接受新的预取请求。 */
    fun cancel() = synchronized(lock) {
        isCancelled.set(true)
        cancelPrefetch()
        contentChannel.cancel()
        pages.clear()
        loadingPages.clear()
    }

    fun hasMorePages(): Boolean {
        if (isCompleted.get()) return false
        val maxLoadedIndex = if (pages.isEmpty()) -1 else pages.keys.max()
        val currentPage = pages[maxLoadedIndex] ?: return false
        return !currentPage.nextUrl.isNullOrBlank()
    }

    /**
     * 保存完整内容到缓存文件
     */
    fun saveToCache() {
        try {
            val fullContent = getAllLoadedContent()
            if (fullContent.isNotBlank()) {
                io.legado.app.help.book.BookHelp.saveText(book, bookChapter, fullContent)
                io.legado.app.constant.AppLog.put("懒加载: 已保存完整内容到缓存，章节${bookChapter.index}，长度=${fullContent.length}")
            }
        } catch (e: Exception) {
            io.legado.app.constant.AppLog.put("懒加载保存缓存失败: ${e.localizedMessage}", e)
        }
    }
}
