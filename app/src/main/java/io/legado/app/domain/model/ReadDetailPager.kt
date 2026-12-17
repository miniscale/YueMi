package io.legado.app.domain.model

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ReadDetailQuery(val query: String, val date: String?)

data class ReadDetailCursor(
    val date: String,
    val readTime: Long,
    val deviceId: String,
    val bookName: String,
    val bookAuthor: String,
)

/** 聚合视图只持有已请求页的不可变快照，不向 UI 暴露 Room 可变实体。 */
@Immutable
data class ReadDetailRow(
    val deviceId: String,
    val bookName: String,
    val bookAuthor: String,
    val date: String,
    val readTime: Long,
    val readWords: Long = 0,
    val firstReadTime: Long = 0,
    val lastReadTime: Long = 0,
) {
    val selection get() = RecordSelection.Day(deviceId, bookName, bookAuthor, date)
    val cursor get() = ReadDetailCursor(date, readTime, deviceId, bookName, bookAuthor)
}

data class ReadDetailPage(val rows: List<ReadDetailRow>, val dayTotals: Map<String, Long>)

data class ReadDetailPageState(
    val query: ReadDetailQuery? = null,
    val rows: List<ReadDetailRow> = emptyList(),
    val dayTotals: Map<String, Long> = emptyMap(),
    val loading: Boolean = false,
    val hasMore: Boolean = false,
    val error: String? = null,
)

/**
 * 聚合详情增量分页；入口与发布必须在宿主同一调度器串行调用。
 * 刷新同步推进代次并取消在途请求，取消不合作的旧查询也不能发布过期页。
 * 日期头取完整 SQL 日统计，绝不累加局部页冒充总量。
 */
class ReadDetailPager(
    private val scope: CoroutineScope,
    private val pageSize: Int = 50,
    private val loadPage: suspend (ReadDetailQuery, ReadDetailCursor?, Int) -> ReadDetailPage,
    private val onError: (Throwable) -> Unit = {},
) {
    init { require(pageSize > 0) }

    private val mutableState = MutableStateFlow(ReadDetailPageState())
    val state = mutableState.asStateFlow()
    private var generation = 0L
    private var job: Job? = null
    private var nextCursor: ReadDetailCursor? = null

    fun refresh(query: ReadDetailQuery?) {
        generation++
        job?.cancel()
        nextCursor = null
        mutableState.value = ReadDetailPageState(query = query)
        if (query != null) requestPage(query)
    }

    fun loadMore() {
        val current = mutableState.value
        if (current.loading || current.error != null || !current.hasMore) return
        current.query?.let(::requestPage)
    }

    /** 失败不推进游标，重试只重新请求失败页。 */
    fun retry() {
        val current = mutableState.value
        if (current.loading || current.error == null) return
        current.query?.let(::requestPage)
    }

    private fun requestPage(query: ReadDetailQuery) {
        val requestedGeneration = generation
        val cursor = nextCursor
        mutableState.value = mutableState.value.copy(loading = true, error = null)
        job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val page = loadPage(query, cursor, pageSize)
                if (requestedGeneration != generation) return@launch
                nextCursor = page.rows.lastOrNull()?.cursor ?: cursor
                val current = mutableState.value
                mutableState.value = current.copy(
                    rows = (current.rows + page.rows).distinctBy { it.selection },
                    dayTotals = current.dayTotals + page.dayTotals,
                    loading = false,
                    hasMore = page.rows.size >= pageSize,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (requestedGeneration == generation) {
                    mutableState.value = mutableState.value.copy(error = error.localizedMessage ?: "加载失败")
                    onError(error)
                }
            } finally {
                if (requestedGeneration == generation) {
                    mutableState.value = mutableState.value.copy(loading = false)
                }
            }
        }.also { it.start() }
    }
}
