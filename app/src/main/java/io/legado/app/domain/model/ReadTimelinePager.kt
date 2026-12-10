package io.legado.app.domain.model

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ReadTimelinePageState(
    val sessions: List<ReadTimelineRecord> = emptyList(),
    val loading: Boolean = false,
    val hasMore: Boolean = false,
    val error: String? = null,
)

/**
 * 时间线分页状态机；所有入口和结果发布由宿主的同一调度器串行调用。
 * 代次在刷新入口同步递增，取消不合作的旧查询也不能回写新筛选或失效后的快照。
 */
class ReadTimelinePager(
    private val scope: CoroutineScope,
    private val pageSize: Int,
    private val loadPage: suspend (ReadTimelineQuery, ReadTimelineCursor?, Int) -> List<ReadTimelineRecord>,
    private val onError: (Throwable) -> Unit = {},
    private val onPage: suspend (List<ReadTimelineRecord>, () -> Boolean) -> Unit = { _, _ -> },
    // 只准备本页批量元数据；封面网络补全仍在发布后的 onPage 中执行。
    private val onPrepare: suspend (List<ReadTimelineRecord>, () -> Boolean) -> Unit = { _, _ -> },
) {
    private val mutableState = MutableStateFlow(ReadTimelinePageState())
    val state = mutableState.asStateFlow()
    private var query: ReadTimelineQuery? = null
    private var generation = 0L
    private var requestToken = 0L
    private val jobs = mutableSetOf<Job>()

    fun refresh(query: ReadTimelineQuery?) {
        generation++
        jobs.toList().forEach { it.cancel() }
        jobs.clear()
        this.query = query
        mutableState.value = ReadTimelinePageState()
        if (query != null) requestPage(query, null)
    }

    fun loadMore() {
        val current = mutableState.value
        val activeQuery = query ?: return
        if (current.loading || !current.hasMore) return
        val last = current.sessions.lastOrNull() ?: return
        requestPage(activeQuery, ReadTimelineCursor(last.startTime, last.id))
    }

    private fun requestPage(query: ReadTimelineQuery, cursor: ReadTimelineCursor?) {
        val requestedGeneration = generation
        val requestedToken = ++requestToken
        // 必须在 launch 前占位，连续滚动回调不能调度同一游标两次。
        mutableState.value = mutableState.value.copy(loading = true, error = null)
        lateinit var job: Job
        job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val page = loadPage(query, cursor, pageSize)
                if (requestedGeneration != generation) return@launch
                // 发布前完成批量读取，避免行组件抢先触发逐书查询。
                onPrepare(page) { requestedGeneration == generation }
                if (requestedGeneration != generation) return@launch
                val sessions = if (cursor == null) page else mutableState.value.sessions + page
                mutableState.value = ReadTimelinePageState(
                    sessions = sessions.distinctBy { it.id },
                    hasMore = page.size >= pageSize,
                )
                // 列表已发布；元数据补全不进入首屏发布路径。
                onPage(page) { requestedGeneration == generation }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (requestedGeneration == generation && requestedToken == requestToken) {
                    mutableState.value = mutableState.value.copy(error = error.localizedMessage ?: "加载失败")
                    onError(error)
                }
            } finally {
                if (requestedGeneration == generation && requestedToken == requestToken) {
                    mutableState.value = mutableState.value.copy(loading = false)
                }
                jobs.remove(job)
            }
        }
        jobs += job
        job.start()
    }
}
