package io.legado.app.model.webBook

import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.entities.SearchBook
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.config.AppConfig
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.mapParallelSafe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import splitties.init.appCtx
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.min

/**
 * 书源搜索状态记录
 */
data class SourceSearchRecord(
    val sourceName: String,
    val sourceUrl: String,
    var startTime: Long,
    var endTime: Long? = null,
    var status: Status = Status.PENDING,
    var resultCount: Int = 0,
    var errorMsg: String? = null
) {
    enum class Status {
        PENDING, RUNNING, SUCCESS, EMPTY, FAILED
    }

    val duration: Long
        get() = (endTime ?: System.currentTimeMillis()) - startTime
}

/**
 * 多源并发搜索模型
 *
 * 管理多书源并发搜索，支持：
 * - 线程池并发搜索
 * - 搜索结果合并与去重
 * - 精确搜索模式
 * - 搜索暂停/恢复/取消
 * - 分页搜索
 *
 * 搜索结果按匹配度排序：
 * 1. 精确匹配（书名或作者完全等于搜索词）
 * 2. 标签匹配（分类包含搜索词）
 * 3. 包含匹配（书名或作者包含搜索词）
 * 4. 其他结果
 *
 * @property scope 协程作用域
 * @property callBack 搜索回调接口
 */
class SearchModel(private val scope: CoroutineScope, private val callBack: CallBack) {
    val threadCount = AppConfig.threadCount
    private var searchPool: ExecutorCoroutineDispatcher? = null
    private var mSearchId = 0L
    private var searchPage = 1
    private var searchKey: String = ""
    private var bookSourceParts = emptyList<BookSourcePart>()
    private var index = SearchIndex("")
    private var searchBooks: List<SearchBook> = emptyList()
    private var searchJob: Job? = null
    private var workingState = MutableStateFlow(true)
    /** 书源搜索状态记录，按书源URL索引 */
    @Volatile private var sourceRecords = ConcurrentHashMap<String, SourceSearchRecord>()

    fun currentRecords() = sourceRecords.values.toList()

    /**
     * 初始化搜索线程池
     *
     * 创建固定大小的线程池，线程数取配置值和最大线程数的较小值。
     */
    private fun initSearchPool() {
        searchPool?.close()
        searchPool = Executors
            .newFixedThreadPool(min(threadCount, AppConst.MAX_THREAD)).asCoroutineDispatcher()
    }

    /**
     * 执行搜索
     *
     * @param searchId 搜索ID，用于区分不同搜索请求
     * @param key 搜索关键词
     */
    fun search(searchId: Long, key: String) {
        if (searchId != mSearchId) {
            if (key.isEmpty()) {
                return
            }
            searchKey = key
            if (mSearchId != 0L) {
                close()
            }
            searchBooks = emptyList()
            index = SearchIndex(key)
            bookSourceParts = callBack.searchSources()
            if (bookSourceParts.isEmpty()) {
                callBack.onSearchCancel(NoStackTraceException("启用书源为空"))
                return
            }
            mSearchId = searchId
            searchPage = 1
            initSearchPool()
        } else {
            searchPage++
        }
        startSearch()
    }

    /**
     * 启动并发搜索
     *
     * 使用Flow并发执行多书源搜索，每个书源搜索超时30秒。
     * 搜索结果实时合并并回调通知UI更新。
     */
    private fun startSearch() {
        val precision = appCtx.getPrefBoolean(PreferKey.precisionSearch)
        val records = ConcurrentHashMap<String, SourceSearchRecord>()
        sourceRecords = records
        val gate = SearchProgressGate()
        val results = index
        val parts = bookSourceParts
        val key = searchKey
        val page = searchPage
        var completed = 0
        var hasMore = false
        fun publish(force: Boolean = false) {
            if (sourceRecords === records && callBack.wantsSourceStates() &&
                (force || gate.shouldPublish(System.nanoTime() / 1_000_000))) {
                callBack.onSourceStatesChanged(records.values.toList())
            }
        }
        searchJob = scope.launch(searchPool!!) {
            flow {
                for (bs in parts) {
                    bs.getBookSource()?.let { source ->
                        records[source.bookSourceUrl] = SourceSearchRecord(
                            sourceName = source.bookSourceName,
                            sourceUrl = source.bookSourceUrl,
                            startTime = System.currentTimeMillis(),
                            status = SourceSearchRecord.Status.PENDING
                        )
                        publish()
                        emit(source)
                    }
                    workingState.first { it }
                }
            }.onStart {
                callBack.onSearchStart()
            }.mapParallelSafe(threadCount) { source ->
                val url = source.bookSourceUrl
                val record = records.getValue(url).copy(status = SourceSearchRecord.Status.RUNNING)
                records[url] = record
                publish()
                var error: Throwable? = null
                val result = try {
                    withTimeout(30000L) {
                        WebBook.searchBookAwait(
                            source, key, page,
                            filter = { name, author, kind ->
                                !precision || name.contains(key) ||
                                        author.contains(key) ||
                                        kind?.contains(key) == true
                            })
                    }
                } catch (e: Throwable) {
                    currentCoroutineContext().ensureActive()
                    error = e
                    emptyList()
                }
                records[url] = record.copy(
                    status = when {
                        error != null -> SourceSearchRecord.Status.FAILED
                        result.isEmpty() -> SourceSearchRecord.Status.EMPTY
                        else -> SourceSearchRecord.Status.SUCCESS
                    },
                    resultCount = result.size,
                    endTime = System.currentTimeMillis(),
                    errorMsg = error?.localizedMessage
                )
                publish()
                result
            }.onEach { items ->
                for (book in items) {
                    book.releaseHtmlData()
                }
                hasMore = hasMore || items.isNotEmpty()

                if (items.isNotEmpty()) {
                    appDb.searchBookDao.insert(*items.toTypedArray())
                    val merged = results.merge(items, precision)
                    currentCoroutineContext().ensureActive()
                    if (records !== sourceRecords) return@onEach
                    searchBooks = merged
                }

                currentCoroutineContext().ensureActive()
                if (records !== sourceRecords) return@onEach
                callBack.onSearchSuccess(searchBooks)
                callBack.onSearchProgress(++completed, parts.size, searchBooks.size)
            }.onCompletion {
                if (it == null && records === sourceRecords) {
                    publish(force = true)
                    callBack.onSearchFinish(searchBooks.isEmpty(), hasMore)
                }
            }.catch {
                AppLog.put("书源搜索出错\n${it.localizedMessage}", it)
            }.collect()
        }
    }

    /**
     * 暂停搜索
     */
    fun pause() {
        workingState.value = false
    }

    /**
     * 恢复搜索
     */
    fun resume() {
        workingState.value = true
    }

    /**
     * 取消搜索
     */
    fun cancelSearch() {
        close()
        callBack.onSearchCancel()
    }

    /**
     * 关闭搜索资源
     *
     * 取消搜索任务并关闭线程池。
     */
    fun close() {
        searchJob?.cancel()
        searchPool?.close()
        searchPool = null
        mSearchId = 0L
        sourceRecords = ConcurrentHashMap()
    }

    /**
     * 搜索回调接口
     */
    interface CallBack {
        /** 获取搜索范围（书源列表） */
        fun searchSources(): List<BookSourcePart>
        fun wantsSourceStates(): Boolean = false
        /** 搜索开始回调 */
        fun onSearchStart()
        /** 搜索成功回调（实时更新） */
        fun onSearchSuccess(searchBooks: List<SearchBook>)
        /** 搜索进度回调（每完成一个书源后触发） */
        fun onSearchProgress(completed: Int, total: Int, resultCount: Int)
        /** 搜索完成回调 */
        fun onSearchFinish(isEmpty: Boolean, hasMore: Boolean)
        /** 搜索取消回调 */
        fun onSearchCancel(exception: Throwable? = null)
        /** 书源状态变化回调 */
        fun onSourceStatesChanged(records: List<SourceSearchRecord>)
    }
}