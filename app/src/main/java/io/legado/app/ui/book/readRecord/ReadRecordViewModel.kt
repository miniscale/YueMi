package io.legado.app.ui.book.readRecord

import io.legado.app.domain.model.RecordSelection
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.constant.AppConst
import io.legado.app.constant.PreferKey
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.dao.DailyReadStat
import io.legado.app.data.entities.readRecord.ReadRecord
import io.legado.app.data.entities.readRecord.ReadRecordDetail
import io.legado.app.data.entities.readRecord.ReadRecordSession
import io.legado.app.data.repository.BookRepository
import io.legado.app.data.repository.ReadRecordRepository
import io.legado.app.domain.gateway.ReadRecordMetadataGateway
import io.legado.app.domain.model.ReadDetailPager
import io.legado.app.domain.model.ReadDetailQuery
import io.legado.app.domain.model.ReadDetailRow
import io.legado.app.domain.model.ReadTimelinePager
import io.legado.app.domain.model.ReadTimelineRecord
import io.legado.app.domain.model.ReadTimelineQuery
import io.legado.app.domain.model.ReadTimelineSession
import io.legado.app.domain.model.mergeTimelineSessions
import io.legado.app.help.config.AppConfig
import io.legado.app.utils.getPrefInt
import io.legado.app.utils.putPrefInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.awaitAll
import io.legado.app.data.entities.Book
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import splitties.init.appCtx

private const val TAG = "AppTag.ReadRecordViewModel"

internal fun recordDays(now: () -> java.time.ZonedDateTime = { java.time.ZonedDateTime.now() }) =
    kotlinx.coroutines.flow.flow {
        while (true) {
            val time = now()
            emit(time.toLocalDate())
            val next = time.toLocalDate().plusDays(1).atStartOfDay(time.zone)
            kotlinx.coroutines.delay(java.time.Duration.between(time, next).toMillis().coerceAtLeast(1))
        }
    }

data class ReadRecordUiState(
    val isLoading: Boolean = true,
    val totalReadTime: Long = 0,
    val todayReadTime: Long = 0,
    val monthReadTime: Long = 0,
    val activeDays: Int = 0,
    val currentStreak: Int = 0,
    val longestStreak: Int = 0,
    val todayBookCount: Int = 0,
    val aggregateRows: List<ReadDetailRow> = emptyList(),
    val aggregateRowsByDate: Map<String, List<ReadDetailRow>> = emptyMap(),
    val aggregateDayTotals: Map<String, Long> = emptyMap(),
    val aggregateLoading: Boolean = false,
    val aggregateHasMore: Boolean = false,
    val aggregateError: String? = null,
    val timelineRecords: Map<String, List<ReadTimelineSession>> = emptyMap(),
    val latestRecords: List<ReadRecord> = emptyList(),
    val readTimeRecords: List<ReadRecord> = emptyList(),
    val selectedDate: LocalDate? = null,
    val searchKey: String? = null,
    val dailyReadCounts: Map<LocalDate, Int> = emptyMap(),
    val dailyReadTimes: Map<LocalDate, Long> = emptyMap(),
    val isSelectionMode: Boolean = false,
    val selectedRecords: Set<RecordSelection> = emptySet(),
    val timelineHasMore: Boolean = false,
    val timelineLoadingMore: Boolean = false,
    val timelineError: String? = null,
)

enum class DisplayMode {
    AGGREGATE,
    TIMELINE,
    LATEST,
    READ_TIME,
}

/** 轻量级统计数据（SQL 聚合，始终加载）。 */
private data class StatsData(
    val today: LocalDate,
    val totalReadTime: Long,
    val dailyStats: List<DailyReadStat>,
    val todayReadTime: Long,
    val todayBookCount: Int,
)

/** 搜索 + 日期筛选状态。 */
private data class FilterState(
    val query: String,
    val dateStr: String?,
)

@OptIn(ExperimentalCoroutinesApi::class)
class ReadRecordViewModel(
    private val repository: ReadRecordRepository = ReadRecordRepository(appDb.readRecordDao),
    private val bookRepository: ReadRecordMetadataGateway = BookRepository(),
    initialDisplayMode: DisplayMode? = null,
) : ViewModel() {

    private val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).apply {
        timeZone = TimeZone.getDefault()
    }

    private val _displayMode = MutableStateFlow(initialDisplayMode ?: loadDisplayMode())
    val displayMode = _displayMode.asStateFlow()
    private val _enableReadRecord = MutableStateFlow(AppConfig.enableReadRecord)
    val enableReadRecord = _enableReadRecord.asStateFlow()
    private val _searchKey = MutableStateFlow("")
    private val _selectedDate = MutableStateFlow<LocalDate?>(null)
    private val _isSelectionMode = MutableStateFlow(false)
    private val _selectedRecords = MutableStateFlow<Set<RecordSelection>>(emptySet())

    init {
        viewModelScope.launch(Dispatchers.IO) {
            if (appCtx.getPrefInt(PreferKey.readRecordRepairVersion) < ReadRecordRepository.CURRENT_REPAIR_VERSION) {
                repository.repairRecords { bookName ->
                    bookRepository.getAuthorByBookName(bookName)
                }
                appCtx.putPrefInt(
                    PreferKey.readRecordRepairVersion,
                    ReadRecordRepository.CURRENT_REPAIR_VERSION,
                )
            }
        }
    }

    private fun loadDisplayMode(): DisplayMode {
        val savedOrdinal = appCtx.getPrefInt(PreferKey.readRecordDisplayMode, DisplayMode.AGGREGATE.ordinal)
        return enumValueOf<DisplayMode>(DisplayMode.values().getOrNull(savedOrdinal)?.name ?: DisplayMode.AGGREGATE.name)
    }

    // ==================== 拆分后的 Flow ====================

    /** 搜索 + 日期筛选状态（派生自 _searchKey 和 _selectedDate） */
    private val filterState = combine(_searchKey, _selectedDate) { query, date ->
        FilterState(query, date?.format(DateTimeFormatter.ISO_LOCAL_DATE))
    }

    /**
     * 轻量级统计数据 Flow —— SQL 聚合，始终加载。
     */
    private val resumeTick = MutableStateFlow(0L)
    private var isResumed = false

    private val statsFlow = resumeTick.flatMapLatest { recordDays() }.flatMapLatest { day ->
        combine(
            repository.getTotalReadTime(),
            repository.getDailyStats(),
            repository.getReadTimeByDate(day.toString()),
            repository.getBookCountByDate(day.toString()),
        ) { total, daily, time, count -> StatsData(day, total, daily, time, count) }
    }

    /**
     * 阅读记录 Flow（SummaryCard + LATEST / READ_TIME 模式共用）。
     */
    private val recordsFlow = filterState.flatMapLatest { filter ->
        if (filter.dateStr == null) {
            repository.getRecordsWithDetailTime(filter.query)
        } else {
            repository.getRecordsByDate(filter.query, filter.dateStr)
        }
    }

    /** 选择模式状态 */
    private val selectionState = combine(_isSelectionMode, _selectedRecords) { isSel, selRecs ->
        isSel to selRecs
    }

    // ==================== TIMELINE 分页加载 ====================

    private val timelinePager = ReadTimelinePager(
        scope = viewModelScope,
        pageSize = 50,
        loadPage = { query, cursor, limit ->
            withContext(Dispatchers.IO) {
                repository.loadSessionsPage(query.query, query.date, cursor?.startTime, limit, cursor?.id)
            }
        },
        onError = { AppLog.put("$TAG: 时间线加载失败", it) },
        onPrepare = { sessions, isCurrent ->
            if (isCurrent()) {
                bookRepository.prepareReadRecordMetadata(sessions.map {
                    io.legado.app.domain.model.ReadRecordBookKey(it.bookName, it.bookAuthor)
                }.distinct())
            }
        },
        onPage = { sessions, isCurrent -> prefetchMetadata(sessions, isCurrent) },
    )

    private val aggregatePager = ReadDetailPager(
        scope = viewModelScope,
        pageSize = 50,
        loadPage = { query, cursor, limit ->
            withContext(Dispatchers.IO) {
                repository.loadDetailsPage(query.query, query.date, cursor, limit)
            }
        },
        onError = { AppLog.put("$TAG: 聚合阅读记录加载失败", it) },
    )

    private data class AggregateSelectionRetry(
        val query: ReadDetailQuery,
        val selectionGeneration: Long,
    )

    private var currentAggregateQuery: ReadDetailQuery? = null
    private val aggregateObserverError = MutableStateFlow<String?>(null)
    private val aggregateSelectionError = MutableStateFlow<String?>(null)
    private var pendingAggregateSelectionRetry: AggregateSelectionRetry? = null
    private var aggregateSelectionJob: Job? = null
    private var aggregateSelectionRequest: AggregateSelectionRetry? = null
    private var detailChangesJob: Job? = null
    private var selectionGeneration = 0L

    private var sessionChangesJob: Job? = null
    private val sessionChangesError = MutableStateFlow<String?>(null)

    /** 页面进入 RESUMED 时启动详情/会话监听；重复调用不会重复刷新或重复订阅。 */
    fun onResume() {
        if (isResumed) return
        isResumed = true
        resumeTick.value++
        refreshTimeline()
        refreshAggregate()
        if (sessionChangesError.value == null) ensureSessionChangesObserver(skipInitialRefresh = true)
        if (aggregateObserverError.value == null) ensureDetailChangesObserver(skipInitialRefresh = true)
    }

    /** 页面离开 RESUMED 即取消页面专属 Room 监听，恢复时重新订阅。 */
    fun onPause() {
        if (!isResumed) return
        isResumed = false
        detailChangesJob?.cancel()
        detailChangesJob = null
        sessionChangesJob?.cancel()
        sessionChangesJob = null
        aggregateSelectionJob?.cancel()
        aggregateSelectionJob = null
        aggregateSelectionRequest = null
        pendingAggregateSelectionRetry = null
        selectionGeneration++
    }

    private fun ensureDetailChangesObserver(skipInitialRefresh: Boolean = false) {
        if (detailChangesJob?.isActive == true) return
        if (!isResumed) return
        detailChangesJob = viewModelScope.launch {
            var isFirstEmission = true
            try {
                repository.observeDetailChanges().collect {
                    aggregateObserverError.value = null
                    if (skipInitialRefresh && isFirstEmission) {
                        isFirstEmission = false
                        return@collect
                    }
                    isFirstEmission = false
                    if (_displayMode.value == DisplayMode.AGGREGATE) refreshAggregate()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                AppLog.put("$TAG: 聚合阅读记录更新监听失败", error)
                aggregateObserverError.value = error.localizedMessage ?: "阅读记录更新监听失败"
            }
        }
    }

    /** 筛选入口同步作废旧页，避免 Flow 尚未派发时旧查询短暂发布。 */
    private fun refreshAggregate(invalidateSelection: Boolean = true) {
        if (invalidateSelection) invalidateAggregateSelectionRequest()
        currentAggregateQuery = if (_displayMode.value == DisplayMode.AGGREGATE) {
            ReadDetailQuery(_searchKey.value, _selectedDate.value?.format(DateTimeFormatter.ISO_LOCAL_DATE))
        } else null
        aggregatePager.refresh(currentAggregateQuery)
    }

    /** 筛选或数据刷新时使全选请求失效，避免旧查询继续占用 IO。 */
    private fun invalidateAggregateSelectionRequest() {
        selectionGeneration++
        pendingAggregateSelectionRetry = null
        aggregateSelectionError.value = null
        aggregateSelectionJob?.cancel()
        aggregateSelectionJob = null
        aggregateSelectionRequest = null
        if (_displayMode.value == DisplayMode.AGGREGATE) {
            _selectedRecords.value = emptySet()
            _isSelectionMode.value = false
        }
    }

    /** 监听失败后保留错误，只有用户重试才重订阅，避免数据库故障时无限重试。 */
    private fun ensureSessionChangesObserver(skipInitialRefresh: Boolean = false) {
        if (sessionChangesJob?.isActive == true) return
        if (!isResumed) return
        sessionChangesJob = viewModelScope.launch {
            var isFirstEmission = true
            try {
                repository.observeSessionChanges().collect {
                    // 不对行数去重：更新章节、等量替换和合并同样必须失效。
                    if (isFirstEmission && skipInitialRefresh) {
                        isFirstEmission = false
                        return@collect
                    }
                    isFirstEmission = false
                    sessionChangesError.value = null
                    bookRepository.invalidateReadRecordMetadata()
                    if (_displayMode.value == DisplayMode.TIMELINE) refreshTimeline()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                AppLog.put("$TAG: 时间线会话更新监听失败", error)
                sessionChangesError.value = "时间线更新监听失败：${error.localizedMessage ?: "加载失败"}"
            }
        }
    }

    private fun refreshTimeline() {
        val query = if (_displayMode.value == DisplayMode.TIMELINE) {
            ReadTimelineQuery(_searchKey.value, _selectedDate.value?.format(DateTimeFormatter.ISO_LOCAL_DATE))
        } else null
        timelinePager.refresh(query)
    }

    fun loadMoreTimelineSessions() = timelinePager.loadMore()

    fun loadMoreAggregateDetails() = aggregatePager.loadMore()

    fun retryAggregateDetails() {
        if (_displayMode.value != DisplayMode.AGGREGATE) return
        val pendingSelection = pendingAggregateSelectionRetry
        val canRetrySelection = pendingSelection != null &&
            pendingSelection.query == currentAggregateQuery &&
            pendingSelection.selectionGeneration == selectionGeneration
        if (!canRetrySelection) pendingAggregateSelectionRetry = null

        if (aggregateObserverError.value != null) {
            aggregateObserverError.value = null
            ensureDetailChangesObserver(skipInitialRefresh = true)
            refreshAggregate(invalidateSelection = !canRetrySelection)
        } else {
            aggregatePager.retry()
        }

        if (canRetrySelection && pendingSelection != null) {
            pendingAggregateSelectionRetry = null
            aggregateSelectionError.value = null
            loadAggregateSelection(pendingSelection.query, pendingSelection.selectionGeneration)
        }
    }

    private fun loadAggregateSelection(query: ReadDetailQuery, generation: Long) {
        val request = AggregateSelectionRetry(query, generation)
        val activeJob = aggregateSelectionJob
        if (activeJob?.isActive == true) {
            if (aggregateSelectionRequest == request) return
            activeJob.cancel()
        }

        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                val selected = withContext(Dispatchers.IO) {
                    repository.getDetailSelection(query.query, query.date)
                }
                if (currentAggregateQuery == query && selectionGeneration == generation) {
                    setSelection(selected, publishFromSelectAll = true)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                AppLog.put("$TAG: 全选聚合阅读记录失败", error)
                if (currentAggregateQuery == query && selectionGeneration == generation) {
                    pendingAggregateSelectionRetry = AggregateSelectionRetry(query, generation)
                    aggregateSelectionError.value = error.localizedMessage ?: "全选阅读记录失败"
                }
            } finally {
                if (aggregateSelectionJob === coroutineContext[Job]) {
                    aggregateSelectionJob = null
                    aggregateSelectionRequest = null
                }
            }
        }
        aggregateSelectionRequest = request
        aggregateSelectionJob = job
        job.start()
    }

    fun retryTimeline() {
        if (_displayMode.value == DisplayMode.TIMELINE) {
            sessionChangesError.value = null
            ensureSessionChangesObserver(skipInitialRefresh = true)
            refreshTimeline()
        }
    }

    /** 页面发布后补全封面，复用已批量准备的元数据；失效后不再调度旧页任务。 */
    private suspend fun prefetchMetadata(
        sessions: List<ReadTimelineRecord>,
        isCurrent: () -> Boolean,
    ) {
        if (!isCurrent()) return
        val keys = sessions.map {
            io.legado.app.domain.model.ReadRecordBookKey(it.bookName, it.bookAuthor)
        }.distinct()
        coroutineScope {
            keys.map { key ->
                async(Dispatchers.IO) {
                    if (isCurrent()) bookRepository.getBookCoverByNameAndAuthor(key.name, key.author)
                }
            }.awaitAll()
        }
    }

    /** Timeline + 选择模式合并状态（用于 combine，避免超过 5 路合流） */
    private data class ExtraState(
        val timelineRecords: Map<String, List<ReadTimelineSession>>,
        val timelineHasMore: Boolean,
        val timelineLoadingMore: Boolean,
        val timelineError: String?,
        val aggregateRows: List<ReadDetailRow>,
        val aggregateRowsByDate: Map<String, List<ReadDetailRow>>,
        val aggregateDayTotals: Map<String, Long>,
        val aggregateLoading: Boolean,
        val aggregateHasMore: Boolean,
        val aggregateError: String?,
        val isSelectionMode: Boolean,
        val selectedRecords: Set<RecordSelection>,
    )

    private val aggregateError = combine(
        aggregateObserverError,
        aggregateSelectionError,
    ) { observerError, selectionError -> selectionError ?: observerError }

    // 仅在分页内容变化时重建 O(n) 派生结构，选择状态和加载标记变化不重复 groupBy。
    // 页数据与其派生映射在同一个 state emission 中形成快照，避免并行合流短暂混用新旧页。
    private val timelineData = timelinePager.state.map { page ->
        page to buildTimelineMap(page.sessions)
    }
    private val aggregateData = aggregatePager.state.map { page ->
        page to page.rows.groupBy { it.date }
    }

    private val extraState = combine(
        timelineData,
        aggregateData,
        selectionState,
        sessionChangesError,
        aggregateError,
    ) { (page, timelineRecords), (aggregate, aggregateRowsByDate), selection, observerError, aggregateError ->
        val (isSel, selRecs) = selection
        ExtraState(
            timelineRecords = timelineRecords,
            timelineHasMore = page.hasMore,
            timelineLoadingMore = page.loading,
            timelineError = observerError ?: page.error,
            aggregateRows = aggregate.rows,
            aggregateRowsByDate = aggregateRowsByDate,
            aggregateDayTotals = aggregate.dayTotals,
            aggregateLoading = aggregate.loading,
            aggregateHasMore = aggregate.hasMore,
            aggregateError = aggregateError ?: aggregate.error,
            isSelectionMode = isSel,
            selectedRecords = selRecs,
        )
    }

    /**
     * UI 状态 Flow —— 组合统计数据、记录、模式数据、筛选状态和额外状态（timeline 分页 + 选择模式）。
     */
    val uiState: StateFlow<ReadRecordUiState> = combine(
        statsFlow,
        recordsFlow,
        filterState,
        extraState,
    ) { stats, records, filter, extra ->
        val selectedDate = filter.dateStr?.let { LocalDate.parse(it, DateTimeFormatter.ISO_LOCAL_DATE) }

        // daily stats 转 Map
        val dailyReadCounts = stats.dailyStats.associate {
            LocalDate.parse(it.date, DateTimeFormatter.ISO_LOCAL_DATE) to it.readCount
        }
        val dailyReadTimes = stats.dailyStats.associate {
            LocalDate.parse(it.date, DateTimeFormatter.ISO_LOCAL_DATE) to it.totalReadTime
        }

        // 活跃日 = 有阅读记录的天数
        val activeDays = dailyReadCounts.size

        // 本月阅读时长 = 当月各天阅读时长之和
        val currentMonth = stats.today.withDayOfMonth(1)
        val monthReadTime = dailyReadTimes.entries
            .filter { it.key >= currentMonth && it.key < currentMonth.plusMonths(1) }
            .sumOf { it.value }

        // 连续阅读天数：从有阅读记录的日期集合中计算
        val sortedActiveDates = dailyReadCounts.keys.sorted()
        val activeDateSet = dailyReadCounts.keys
        val currentStreak = calcCurrentStreak(activeDateSet, stats.today)
        val longestStreak = calcLongestStreak(sortedActiveDates)

        ReadRecordUiState(
            isLoading = false,
            totalReadTime = stats.totalReadTime,
            todayReadTime = stats.todayReadTime,
            monthReadTime = monthReadTime,
            activeDays = activeDays,
            currentStreak = currentStreak,
            longestStreak = longestStreak,
            todayBookCount = stats.todayBookCount,
            aggregateRows = extra.aggregateRows,
            aggregateRowsByDate = extra.aggregateRowsByDate,
            aggregateDayTotals = extra.aggregateDayTotals,
            aggregateLoading = extra.aggregateLoading,
            aggregateHasMore = extra.aggregateHasMore,
            aggregateError = extra.aggregateError,
            timelineRecords = extra.timelineRecords,
            latestRecords = records,
            readTimeRecords = records.sortedByDescending { it.readTime },
            selectedDate = selectedDate,
            searchKey = filter.query,
            dailyReadCounts = dailyReadCounts,
            dailyReadTimes = dailyReadTimes,
            isSelectionMode = extra.isSelectionMode,
            selectedRecords = extra.selectedRecords,
            timelineHasMore = extra.timelineHasMore,
            timelineLoadingMore = extra.timelineLoadingMore,
            timelineError = extra.timelineError,
        )
    }.flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = ReadRecordUiState(isLoading = true),
        )

    /**
     * 构建时间线 Map：按日期分组 + 合并连续会话。
     */
    private fun buildTimelineMap(sessions: List<ReadTimelineRecord>): Map<String, List<ReadTimelineSession>> = sessions
        .groupBy { dateFormat.format(Date(it.startTime)) }
        .mapValues { (_, daySessions) -> mergeTimelineSessions(daySessions) }
        .toSortedMap(compareByDescending { it })

    fun setSearchKey(query: String) {
        if (_searchKey.value != query) exitSelectionMode()
        _searchKey.value = query
        refreshTimeline()
        refreshAggregate()
    }

    fun setDisplayMode(mode: DisplayMode) {
        if (_displayMode.value != mode) exitSelectionMode()
        _displayMode.value = mode
        refreshTimeline()
        refreshAggregate()
        appCtx.putPrefInt(PreferKey.readRecordDisplayMode, mode.ordinal)
    }

    fun setEnableReadRecord(enabled: Boolean) {
        AppConfig.enableReadRecord = enabled
        _enableReadRecord.value = enabled
    }

    fun setSelectedDate(date: LocalDate?) {
        if (_selectedDate.value != date) exitSelectionMode()
        _selectedDate.value = date
        refreshTimeline()
        refreshAggregate()
    }

    fun deleteDetail(detail: ReadRecordDetail) {
        viewModelScope.launch { repository.deleteDetail(detail) }
    }

    fun deleteDetail(detail: ReadDetailRow) = deleteDetail(
        ReadRecordDetail(
            detail.deviceId, detail.bookName, detail.bookAuthor, detail.date,
            detail.readTime, detail.readWords, detail.firstReadTime, detail.lastReadTime,
        ),
    )

    fun deleteSession(session: ReadTimelineSession) {
        viewModelScope.launch { repository.deleteTimelineSessions(session.members) }
    }

    fun deleteReadRecord(record: ReadRecord) {
        viewModelScope.launch {
            val selectedDate = _selectedDate.value?.format(DateTimeFormatter.ISO_LOCAL_DATE)
            if (selectedDate == null) {
                repository.deleteReadRecord(record)
            } else {
                repository.deleteReadRecordByDate(record, selectedDate)
            }
        }
    }

    suspend fun getChapterTitle(bookName: String, bookAuthor: String, chapterIndexLong: Long): String? = bookRepository.getChapterTitle(bookName, bookAuthor, chapterIndexLong.toInt())

    suspend fun getBookDurChapterTitle(bookName: String, bookAuthor: String): String? =
        bookRepository.getBookDurChapterTitle(bookName, bookAuthor)

    suspend fun getBookCover(bookName: String, bookAuthor: String): String? =
        bookRepository.getBookCoverByNameAndAuthor(bookName, bookAuthor)

    fun getConfiguredDefaultCover(): String? = bookRepository.getConfiguredDefaultCover()

    suspend fun getMergeCandidates(targetRecord: ReadRecord): List<ReadRecord> = repository.getMergeCandidates(targetRecord)

    fun mergeReadRecords(targetRecord: ReadRecord, sourceRecords: List<ReadRecord>) {
        if (sourceRecords.isEmpty()) return
        viewModelScope.launch {
            repository.mergeReadRecordInto(targetRecord, sourceRecords)
        }
    }

    fun mergeAllSameNameRecords(onResult: (Int) -> Unit) {
        viewModelScope.launch {
            onResult(repository.mergeAllSameNameRecords())
        }
    }

    private fun key(row: ReadRecord): RecordSelection {
        val date = uiState.value.selectedDate
        return if (date == null) RecordSelection.Book(row.deviceId, row.bookName, row.bookAuthor)
        else RecordSelection.Day(row.deviceId, row.bookName, row.bookAuthor, date.toString())
    }

    private fun key(row: ReadRecordDetail) = RecordSelection.Day(row.deviceId, row.bookName, row.bookAuthor, row.date)
    private fun key(row: ReadTimelineSession) = RecordSelection.Sessions(row.members.map { it.id })

    private fun setSelection(rows: Set<RecordSelection>, publishFromSelectAll: Boolean = false) {
        // 用户改变选择时立即取消在途全选查询；全选成功发布不得取消自己。
        if (!publishFromSelectAll) {
            aggregateSelectionJob?.cancel()
            aggregateSelectionRequest = null
        }
        selectionGeneration++
        pendingAggregateSelectionRetry = null
        aggregateSelectionError.value = null
        _selectedRecords.value = rows
        _isSelectionMode.value = rows.isNotEmpty()
    }

    fun exitSelectionMode() = setSelection(emptySet())
    private fun toggle(row: RecordSelection) {
        val current = _selectedRecords.value
        setSelection(if (row in current) current - row else current + row)
    }

    fun enterSelectionMode(row: ReadRecord) = setSelection(setOf(key(row)))
    fun toggleRecordSelection(row: ReadRecord) = toggle(key(row))
    fun isSelected(row: ReadRecord) = key(row) in _selectedRecords.value

    fun enterSelectionMode(row: ReadRecordDetail) = setSelection(setOf(key(row)))
    fun toggleRecordSelection(row: ReadRecordDetail) = toggle(key(row))
    fun isSelected(row: ReadRecordDetail) = key(row) in _selectedRecords.value

    fun enterSelectionMode(row: ReadDetailRow) = setSelection(setOf(row.selection))
    fun toggleRecordSelection(row: ReadDetailRow) = toggle(row.selection)
    fun isSelected(row: ReadDetailRow) = row.selection in _selectedRecords.value

    fun enterSelectionMode(row: ReadTimelineSession) = setSelection(setOf(key(row)))
    fun toggleRecordSelection(row: ReadTimelineSession) = toggle(key(row))
    fun isSelected(row: ReadTimelineSession) = key(row) in _selectedRecords.value

    fun selectAllRecords(displayMode: DisplayMode) {
        val state = uiState.value
        when (displayMode) {
            DisplayMode.AGGREGATE -> {
                val query = currentAggregateQuery ?: return
                loadAggregateSelection(query, selectionGeneration)
            }
            DisplayMode.LATEST -> setSelection(state.latestRecords.map { key(it) }.toSet())
            DisplayMode.READ_TIME -> setSelection(state.readTimeRecords.map { key(it) }.toSet())
            DisplayMode.TIMELINE -> setSelection(state.timelineRecords.values.flatten().map { key(it) }.toSet())
        }
    }

    fun deleteSelectedRecords(rows: Set<RecordSelection>) {
        if (rows.isEmpty() || rows != _selectedRecords.value) return
        viewModelScope.launch {
            try {
                repository.deleteSelection(rows)
                if (rows == _selectedRecords.value) exitSelectionMode()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                AppLog.put("$TAG: 删除阅读记录失败", error)
            }
        }
    }

    fun addTestReadRecord(bookName: String, bookAuthor: String): ReadRecord {
        val deviceId = AppConst.androidId
        val now = System.currentTimeMillis()
        val record = ReadRecord(
            deviceId = deviceId,
            bookName = bookName,
            bookAuthor = bookAuthor,
            readTime = 30 * 60 * 1000L,
            lastRead = now,
        )
        val session = ReadRecordSession(
            deviceId = deviceId,
            bookName = bookName,
            bookAuthor = bookAuthor,
            startTime = now - 30 * 60 * 1000L,
            endTime = now,
            words = 5000L,
        )
        viewModelScope.launch {
            repository.saveReadSession(session)
        }
        return record
    }

}

/**
 * 当前连续阅读天数：从今天（或昨天）开始往前数，连续有阅读记录的最大天数。
 * 参数为 Set 以保证 `in` 操作 O(1) 查找。
 */
private fun calcCurrentStreak(activeDates: Set<LocalDate>, today: LocalDate): Int {
    if (activeDates.isEmpty()) return 0
    val yesterday = today.minusDays(1)
    // 今天有记录则从今天开始；今天没有但昨天有则从昨天开始
    val start = when {
        today in activeDates -> today
        yesterday in activeDates -> yesterday
        else -> return 0
    }
    var streak = 0
    var cursor = start
    while (cursor in activeDates) {
        streak++
        cursor = cursor.minusDays(1)
    }
    return streak
}

/**
 * 历史最长连续阅读天数：遍历所有活跃日期，找出最长连续区间。
 */
private fun calcLongestStreak(activeDates: List<LocalDate>): Int {
    if (activeDates.isEmpty()) return 0
    var longest = 1
    var current = 1
    for (i in 1 until activeDates.size) {
        if (activeDates[i] == activeDates[i - 1].plusDays(1)) {
            current++
            if (current > longest) longest = current
        } else {
            current = 1
        }
    }
    return longest
}
