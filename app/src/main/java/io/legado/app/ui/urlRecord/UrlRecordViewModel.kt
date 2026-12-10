package io.legado.app.ui.urlRecord

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.domain.gateway.UrlRecordGateway
import io.legado.app.domain.model.UrlRecordCursor
import io.legado.app.domain.model.UrlRecordFilter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

/** 访问记录窗口状态；观察任务由可见性控制，历史页只保留轻量游标。 */
class UrlRecordViewModel(
    private val repository: UrlRecordGateway,
    recordEnabled: Boolean,
    private val saveRecordEnabled: (Boolean) -> Unit,
    private val reportError: (String, Throwable) -> Unit
) : ViewModel() {
    private val _uiState = MutableStateFlow<UrlRecordUIState>(UrlRecordUIState.Loading)
    val uiState: StateFlow<UrlRecordUIState> = _uiState.asStateFlow()
    private val _recordCount = MutableStateFlow(0)
    val recordCount: StateFlow<Int> = _recordCount.asStateFlow()
    private val _domains = MutableStateFlow<List<String>>(emptyList())
    val domains = _domains.asStateFlow()
    private val _sourceNames = MutableStateFlow<List<String>>(emptyList())
    val sourceNames = _sourceNames.asStateFlow()
    private val _methods = MutableStateFlow<List<String>>(emptyList())
    val methods = _methods.asStateFlow()
    private val _isRecordEnabled = MutableStateFlow(recordEnabled)
    val isRecordEnabled = _isRecordEnabled.asStateFlow()
    private val _pageIndex = MutableStateFlow(0)
    val pageIndex = _pageIndex.asStateFlow()
    private val _hasNext = MutableStateFlow(false)
    val hasNext = _hasNext.asStateFlow()

    private var filterFailure: String? = null
    private var visible = false
    private var generation = 0L
    private var observations: Job? = null
    private var pageObservation: Job? = null
    private var filter = UrlRecordFilter()
    private val cursors = mutableListOf<UrlRecordCursor?>(null)

    val currentDomain get() = filter.domain
    val currentSourceName get() = filter.sourceName
    val currentMethod get() = filter.method
    val currentSuccess get() = filter.success
    val searchViewQuery get() = filter.keyword

    /** Activity 的 STARTED/STOPPED 边界，幂等；停止时取消四条实际上游。 */
    fun setVisible(visible: Boolean) {
        if (this.visible == visible) return
        this.visible = visible
        generation++
        observations?.cancel()
        pageObservation?.cancel()
        pageObservation = null
        observations = null
        if (!visible) return
        filterFailure = null
        observations = viewModelScope.launch {
            coroutineScope {
                launch { repository.observeDomains().guardErrors("域名筛选").collect { _domains.value = it } }
                launch { repository.observeSourceNames().guardErrors("来源筛选").collect { _sourceNames.value = it } }
                launch { repository.observeMethods().guardErrors("方法筛选").collect { _methods.value = it } }
            }
        }
        observeRecords()
    }

    private fun <T> Flow<T>.guardErrors(operation: String): Flow<T> = catch { error ->
        reportError("访问记录$operation", error)
        filterFailure = error.message ?: "加载失败"
        _uiState.value = UrlRecordUIState.Error(filterFailure!!)
    }

    /** 重启当前有界窗口；捕获筛选/游标快照，拒绝过期任务的迟到结果。 */
    fun observeRecords() {
        generation++
        pageObservation?.cancel()
        pageObservation = null
        if (!visible) return
        val expected = generation
        val queryFilter = filter
        val before = cursors.last()
        _uiState.value = UrlRecordUIState.Loading
        _hasNext.value = false
        pageObservation = viewModelScope.launch {
            repository.observePage(queryFilter, before)
                .catch { error ->
                    reportError("访问记录列表 filter=$queryFilter before=$before", error)
                    if (generation == expected) _uiState.value = UrlRecordUIState.Error(error.message ?: "加载失败")
                }
                .collect { page ->
                    if (generation != expected || !visible) return@collect
                    _recordCount.value = page.total
                    _hasNext.value = page.records.size == UrlRecordGateway.PAGE_SIZE
                    _uiState.value = filterFailure?.let { UrlRecordUIState.Error(it) }
                        ?: if (page.records.isEmpty()) UrlRecordUIState.Empty
                        else UrlRecordUIState.Success(page.records)
                }
        }
    }

    /** 筛选流失败同样需要重建，不能只重试列表查询。 */
    fun retry() {
        if (!visible) return
        setVisible(false)
        setVisible(true)
    }

    fun nextPage() {
        val records = (_uiState.value as? UrlRecordUIState.Success)?.records ?: return
        if (!_hasNext.value) return
        val last = records.lastOrNull() ?: return
        cursors.add(UrlRecordCursor(last.timestamp, last.id))
        _pageIndex.value = cursors.lastIndex
        observeRecords()
    }

    fun previousPage() {
        if (cursors.size <= 1) return
        cursors.removeAt(cursors.lastIndex)
        _pageIndex.value = cursors.lastIndex
        observeRecords()
    }

    fun latestPage() {
        cursors.clear()
        cursors.add(null)
        _pageIndex.value = 0
        observeRecords()
    }

    private fun updateFilter(next: UrlRecordFilter) {
        if (filter == next) return
        filter = next
        latestPage()
    }

    fun filterByDomain(domain: String?) = updateFilter(filter.copy(domain = domain))
    fun filterBySourceName(sourceName: String?) = updateFilter(filter.copy(sourceName = sourceName))
    fun filterByMethod(method: String?) = updateFilter(filter.copy(method = method))
    fun filterByStatus(success: Boolean?) = updateFilter(filter.copy(success = success))
    fun setSearchQuery(query: String?) = updateFilter(filter.copy(keyword = query))
    fun clearAllFilters() = updateFilter(UrlRecordFilter())
    fun hasActiveFilters(): Boolean = filter != UrlRecordFilter()

    suspend fun clearAll(): Int = mutation("清空记录") {
        repository.clearAll().also { latestPage() }
    }
    suspend fun deleteOldRecords(days: Int): Int = mutation("清理${days}天前记录") {
        repository.deleteBefore(beforeDays(days)).also { latestPage() }
    }
    suspend fun getOldRecordsCount(days: Int): Int = mutation("统计${days}天前记录") {
        repository.countBefore(beforeDays(days))
    }

    private suspend fun mutation(operation: String, block: suspend () -> Int): Int = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        reportError(operation, error)
        _uiState.value = UrlRecordUIState.Error(error.message ?: "操作失败")
        0
    }
    private fun beforeDays(days: Int) = System.currentTimeMillis() - days * 24L * 60 * 60 * 1000

    fun setRecordUrl(enabled: Boolean) {
        saveRecordEnabled(enabled)
        _isRecordEnabled.value = enabled
    }
}
