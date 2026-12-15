package io.legado.app.ui.book.read.paragraphReview

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.data.repository.ReviewCardContextChangedException
import io.legado.app.domain.gateway.ParagraphReviewGateway
import io.legado.app.domain.model.ParagraphReviewItem
import io.legado.app.domain.model.ParagraphReviewLocator
import io.legado.app.domain.model.ReviewFilter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 独立段评状态机；gateway 由宿主注入，并负责保证 suspend 数据访问对主线程安全。 */
internal class ParagraphReviewViewModel(
    private var gateway: ParagraphReviewGateway,
    private val favoriteIo: CoroutineDispatcher = Dispatchers.IO,
    private val favoriteNow: () -> Long = { System.currentTimeMillis() },
    private val logError: (String, Throwable) -> Unit,
) : ViewModel() {
    private val mutableState = MutableStateFlow(ParagraphReviewUiState(
        supportsLegacyFallback = gateway.supportsLegacyFallback,
    ))
    val uiState = mutableState.asStateFlow()
    private var blockStore: ReviewBlockStore? = null
    private val blockRules = MutableStateFlow<ReviewBlockRules?>(null)
    private val saving = MutableStateFlow(false)
    val savingBlocks = saving.asStateFlow()
    private val favoriteMutable = MutableStateFlow(ReviewFavoriteUiState(busy = true))
    val favoriteState = favoriteMutable.asStateFlow()
    private var favoriteStore: ReviewFavoriteStore? = null
    private var favoriteLocator: ParagraphReviewLocator? = null
    private var favoriteLoadStarted = false
    // 读到屏蔽规则前不展示原始评论。关键词匹配放在后台，避免长评论拖慢滚动和音频刷新。
    val projection = combine(uiState, blockRules) { state, rules ->
        rules?.project(state) ?: ReviewBlockProjection(ParagraphReviewUiState(loading = true))
    }.flowOn(Dispatchers.Default)
    val rules = blockRules.asStateFlow()
    // 返回和旧页面跳转不能因宿主短暂 STOPPED 丢失。
    private val eventChannel = Channel<ParagraphReviewEvent>(Channel.UNLIMITED)
    val events = eventChannel.receiveAsFlow()
    private var pageJob: Job? = null
    private val replyJobs = mutableMapOf<String, Job>()
    private val inactiveFilters = mutableMapOf<ReviewFilter, FilterSnapshot>()
    private var pagination = FilterPagination()
    private var generation = 0L
    private var initialFallbackTriggered = false
    private var dataIdentityInitialized = false
    private var dataIdentity: String? = null

    init { loadMore() }

    /** 存储仅使用应用上下文，同一面板跨配置变更、切段和切分类复用。 */
    fun prepareBlocks(open: () -> ReviewBlockStore) {
        if (blockStore != null || saving.value) return
        saving.value = true
        viewModelScope.launch {
            try {
                val (store, loaded) = withContext(Dispatchers.IO) { open().let { it to it.load() } }
                blockStore = store
                blockRules.value = loaded
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                blockRules.value = ReviewBlockRules()
                eventChannel.trySend(ParagraphReviewEvent.BlockError)
            } finally {
                saving.value = false
            }
        }
    }

    fun saveBlocks(value: ReviewBlockRules) {
        if (saving.value) return
        val store = blockStore ?: run {
            eventChannel.trySend(ParagraphReviewEvent.BlockError)
            return
        }
        saving.value = true
        viewModelScope.launch {
            try {
                blockRules.value = withContext(Dispatchers.IO) { store.save(value); store.load() }
                onAction(ParagraphReviewAction.DismissBlock)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                eventChannel.trySend(ParagraphReviewEvent.BlockError)
            } finally {
                saving.value = false
            }
        }
    }

    /** 收藏由 ViewModel 独占读写；Route 在定位变化时调用，首次调用会加载本机收藏。 */
    fun prepareFavorites(locator: ParagraphReviewLocator?, open: () -> ReviewFavoriteStore) {
        favoriteLocator = locator
        val current = favoriteMutable.value
        val keys = selectedFavoriteKeys(locator, current.favorites)
        if (keys != current.favoriteKeys) favoriteMutable.value = current.copy(favoriteKeys = keys)
        if (favoriteLoadStarted) return
        favoriteLoadStarted = true
        favoriteMutable.value = favoriteMutable.value.copy(busy = true, error = null)
        viewModelScope.launch {
            try {
                val store = withContext(favoriteIo) { open() }
                val loaded = withContext(favoriteIo) { store.load() }
                favoriteStore = store
                val latest = favoriteMutable.value
                favoriteMutable.value = latest.copy(
                    favorites = loaded,
                    favoriteKeys = selectedFavoriteKeys(favoriteLocator, loaded),
                    busy = false,
                    error = null,
                )
            } catch (cancelled: CancellationException) {
                favoriteMutable.value = favoriteMutable.value.copy(busy = false)
                throw cancelled
            } catch (error: Exception) {
                logError("AppTag.ParagraphReviewViewModel loadFavorites", error)
                favoriteMutable.value = favoriteMutable.value.copy(busy = false)
            }
        }
    }

    /** 同章切段只保留书章身份。首页失败允许原地重试，避免主动切段时自动关闭面板。 */
    fun switchParagraph(next: ParagraphReviewGateway) {
        cancelRequests()
        inactiveFilters.clear()
        pagination = FilterPagination()
        favoriteLocator = null
        favoriteMutable.value = favoriteMutable.value.copy(
            favoriteKeys = emptyMap(),
            showList = false,
            error = null,
        )
        gateway = next
        initialFallbackTriggered = true
        mutableState.value = ParagraphReviewUiState(
            dataEpoch = mutableState.value.dataEpoch + 1,
            supportsLegacyFallback = next.supportsLegacyFallback,
        )
        loadMore()
    }

    fun onAction(action: ParagraphReviewAction) {
        when (action) {
            is ParagraphReviewAction.Filter -> selectFilter(action.filter)
            ParagraphReviewAction.LoadMore -> loadMore()
            ParagraphReviewAction.Retry -> retry()
            is ParagraphReviewAction.ToggleReplies -> toggleReplies(action.rootId)
            ParagraphReviewAction.CollapseAll -> collapseAllReplies()
            is ParagraphReviewAction.MoreReplies -> loadReplies(action.rootId)
            is ParagraphReviewAction.PreviewImage -> mutableState.value = mutableState.value.copy(
                previewImage = action.url, selectedBadge = null,
            )
            ParagraphReviewAction.DismissImage -> mutableState.value = mutableState.value.copy(previewImage = null)
            is ParagraphReviewAction.ShowBadge -> mutableState.value = mutableState.value.copy(
                selectedBadge = action.badge, previewImage = null,
            )
            is ParagraphReviewAction.BlockUser -> mutableState.value = mutableState.value.copy(
                blockCandidate = action.item, showBlocks = true,
            )
            ParagraphReviewAction.DismissBlock -> mutableState.value = mutableState.value.copy(
                blockCandidate = null, showBlocks = false,
            )
            ParagraphReviewAction.DismissBadge -> mutableState.value = mutableState.value.copy(selectedBadge = null)
            is ParagraphReviewAction.ShowCloseDuration -> mutableState.value = mutableState.value.copy(
                showCloseDuration = action.visible,
            )
            ParagraphReviewAction.ShowChapterOverview -> {
                val current = mutableState.value
                if (current.firstPageResolved && current.error != ParagraphReviewError.CONTEXT_INVALID) {
                    mutableState.value = current.copy(showChapterOverview = true)
                }
            }
            ParagraphReviewAction.DismissChapterOverview -> mutableState.value = mutableState.value.copy(
                showChapterOverview = false,
            )
            ParagraphReviewAction.ToggleQuote -> mutableState.value = mutableState.value.copy(quoteExpanded = !mutableState.value.quoteExpanded)
            is ParagraphReviewAction.ToggleFavorite -> toggleFavorite(action.item, action.rootId)
            ParagraphReviewAction.ShowFavorites -> showFavorites()
            ParagraphReviewAction.DismissFavorites -> dismissFavorites()
            is ParagraphReviewAction.RemoveFavorite -> removeFavorite(action.favorite)
            ParagraphReviewAction.DismissFavoriteError -> clearFavoriteError()
            is ParagraphReviewAction.Dismiss -> eventChannel.trySend(ParagraphReviewEvent.Dismiss(action.direction))
            ParagraphReviewAction.Back -> {
                if (mutableState.value.showChapterOverview) {
                    mutableState.value = mutableState.value.copy(showChapterOverview = false)
                } else eventChannel.trySend(ParagraphReviewEvent.Back)
            }
            ParagraphReviewAction.OpenLegacy -> openLegacy()
        }
    }

    fun openLegacy() {
        if (mutableState.value.supportsLegacyFallback) eventChannel.trySend(ParagraphReviewEvent.OpenLegacy)
    }

    fun reportMediaError(context: String, error: Throwable) { logError(context, error) }

    private fun toggleFavorite(item: ParagraphReviewItem, rootId: String?) {
        val current = favoriteMutable.value
        if (current.busy) return
        val locator = favoriteLocator ?: return
        val normalizedRootId = normalizeFavoriteRootId(rootId)
        val existed = current.favorites.any { it.key == reviewFavoriteKey(locator, item.id, normalizedRootId) }
        val updated = reviewFavoritesWithToggle(
            favorites = current.favorites,
            locator = locator,
            quote = mutableState.value.quote,
            item = item,
            now = favoriteNow(),
            rootId = normalizedRootId,
        )
        persistFavorites(updated, if (existed) ReviewFavoriteError.REMOVE_FAILED else ReviewFavoriteError.SAVE_FAILED)
    }

    private fun removeFavorite(favorite: ReviewFavorite) {
        val current = favoriteMutable.value
        if (current.busy) return
        val updated = reviewFavoritesWithoutKey(current.favorites, favorite.key)
        if (updated.size == current.favorites.size) return
        persistFavorites(updated, ReviewFavoriteError.REMOVE_FAILED)
    }

    /** 先写盘成功再发布新快照；失败时列表与当前段选中标记都保持最后一次落盘状态。 */
    private fun persistFavorites(next: List<ReviewFavorite>, failure: ReviewFavoriteError) {
        val current = favoriteMutable.value
        if (current.busy) return
        val store = favoriteStore
        if (store == null) {
            favoriteMutable.value = current.copy(error = failure)
            return
        }
        favoriteMutable.value = current.copy(busy = true, error = null)
        viewModelScope.launch {
            try {
                withContext(favoriteIo) { store.save(next) }
                val latest = favoriteMutable.value
                favoriteMutable.value = latest.copy(
                    favorites = next,
                    favoriteKeys = selectedFavoriteKeys(favoriteLocator, next),
                    busy = false,
                    error = null,
                )
            } catch (cancelled: CancellationException) {
                favoriteMutable.value = favoriteMutable.value.copy(busy = false)
                throw cancelled
            } catch (error: Exception) {
                logError("AppTag.ParagraphReviewViewModel saveFavorites", error)
                val resolved = if (error is ReviewFavoriteLimitException) {
                    ReviewFavoriteError.SAVE_LIMIT_EXCEEDED
                } else failure
                favoriteMutable.value = favoriteMutable.value.copy(busy = false, error = resolved)
            }
        }
    }

    private fun showFavorites() {
        val current = favoriteMutable.value
        if (!current.showList) favoriteMutable.value = current.copy(showList = true)
    }

    private fun dismissFavorites() {
        val current = favoriteMutable.value
        if (!current.busy && current.showList) favoriteMutable.value = current.copy(showList = false)
    }

    private fun clearFavoriteError() {
        val current = favoriteMutable.value
        if (current.error != null) favoriteMutable.value = current.copy(error = null)
    }

    /** 分类独立保留列表和去重进度，标签计数则始终使用最近一次请求确认的值。 */
    fun selectFilter(filter: ReviewFilter) {
        val current = mutableState.value
        if (current.filter == filter) return
        if (current.error == ParagraphReviewError.CONTEXT_INVALID) {
            mutableState.value = current.copy(filter = filter, showChapterOverview = false)
            return
        }
        cancelRequests()
        inactiveFilters[current.filter] = FilterSnapshot(current.forFilterCache(), pagination)
        val saved = inactiveFilters.remove(filter)
        pagination = saved?.pagination ?: FilterPagination()
        val target = saved?.state ?: ParagraphReviewUiState(
            filter = filter, quote = current.quote, dataEpoch = current.dataEpoch,
            supportsLegacyFallback = current.supportsLegacyFallback,
        )
        mutableState.value = target.copy(
            total = current.total, audioCount = current.audioCount, imageCount = current.imageCount,
        )
        if (target.items.isEmpty()) retry()
    }

    private fun cancelRequests() {
        // 先让旧请求失效，避免切回同一分类时迟到的结果污染原分页索引。
        generation++
        pageJob?.cancel()
        pageJob = null
        replyJobs.values.forEach { it.cancel() }
        replyJobs.clear()
    }

    /** 页面恢复时在本地校验数据身份，不包含显示设置；身份未变化时保留完整界面状态。 */
    fun revalidateDataIdentity(identity: String?) {
        if (!dataIdentityInitialized && identity != null) {
            dataIdentityInitialized = true
            dataIdentity = identity
            return
        }
        if (dataIdentityInitialized && dataIdentity == identity) return
        dataIdentityInitialized = true
        dataIdentity = identity
        cancelRequests()
        inactiveFilters.clear()
        pagination = FilterPagination()
        mutableState.value = ParagraphReviewUiState(
            filter = mutableState.value.filter,
            dataEpoch = mutableState.value.dataEpoch + 1,
            supportsLegacyFallback = identity != null && gateway.supportsLegacyFallback,
            hasMore = identity != null,
            error = if (identity == null) ParagraphReviewError.CONTEXT_INVALID else null,
        )
        if (identity != null) loadMore()
    }

    /** 空结果走到末页后才重查首页，过滤产生的中间空页仍接续下一页。 */
    fun retry() {
        val current = mutableState.value
        if (current.error == ParagraphReviewError.CONTEXT_INVALID) return
        if (current.items.isEmpty() && !current.hasMore) {
            pagination = FilterPagination()
            mutableState.value = current.copy(page = -1, pageKey = null, hasMore = true)
        }
        loadMore()
    }

    fun loadMore() {
        val before = mutableState.value
        if (before.loading || !before.hasMore) return
        val requestGeneration = generation
        val nextPage = before.page + 1
        mutableState.value = before.copy(loading = true, error = null)
        pageJob = viewModelScope.launch {
            try {
                val page = gateway.loadPage(nextPage, before.filter)
                if (generation != requestGeneration) return@launch
                val current = mutableState.value
                val merged = pagination.items.append(page.items)
                val repeatedKey = page.pageKey.isNotBlank() && !pagination.seenPageKeys.add(page.pageKey)
                val progressed = if (page.items.isEmpty()) page.pageKey.isNotBlank()
                    else merged.size > current.items.size
                mutableState.value = current.copy(
                    items = merged, page = nextPage, pageKey = page.pageKey,
                    hasMore = page.hasMore && !repeatedKey && progressed,
                    loading = false, error = null,
                    quote = page.quote.ifEmpty { current.quote },
                    // total 是当前分类总数；只有 ALL 可以更新“全部”标签。
                    total = if (before.filter == ReviewFilter.ALL) page.total ?: current.total else current.total,
                    audioCount = page.audioCount
                        ?: page.total?.takeIf { before.filter == ReviewFilter.AUDIO }
                        ?: current.audioCount,
                    imageCount = page.imageCount
                        ?: page.total?.takeIf { before.filter == ReviewFilter.IMAGE }
                        ?: current.imageCount,
                )
            } catch (error: CancellationException) {
                // 数据源可能只取消子请求，而当前页面仍处于活动状态。
                // 保持该页可重试，不要把生命周期取消误判为加载失败。
                if (generation == requestGeneration && currentCoroutineContext().isActive) {
                    mutableState.value = mutableState.value.copy(loading = false, error = ParagraphReviewError.LOAD_FAILED)
                }
                throw error
            } catch (error: Exception) {
                logError("AppTag.ParagraphReviewViewModel loadPage filter=${before.filter} page=$nextPage", error)
                if (generation == requestGeneration) {
                    if (error is ReviewCardContextChangedException) {
                        revalidateDataIdentity(null)
                        return@launch
                    }
                    mutableState.value = mutableState.value.copy(loading = false, error = ParagraphReviewError.LOAD_FAILED)
                    if (before.filter == ReviewFilter.ALL && nextPage == 0 && before.items.isEmpty() &&
                        gateway.supportsLegacyFallback && !initialFallbackTriggered
                    ) {
                        initialFallbackTriggered = true
                        openLegacy()
                    }
                }
            }
        }
    }

    fun toggleReplies(rootId: String) {
        val root = mutableState.value.items.find { it.id == rootId } ?: return
        val previous = mutableState.value.replies[rootId] ?: ParagraphRepliesState(items = replyAccumulator(root).items)
        val next = previous.copy(expanded = !previous.expanded)
        updateReplies(rootId, next)
        if (next.expanded && next.page < 0 && !next.loading) loadReplies(rootId)
    }

    private fun collapseAllReplies() {
        val current = mutableState.value
        if (current.replies.values.none { it.expanded }) return
        mutableState.value = current.copy(replies = current.replies.mapValues { (_, replies) ->
            if (replies.expanded) replies.copy(expanded = false) else replies
        })
    }

    fun loadReplies(rootId: String) {
        val root = mutableState.value.items.find { it.id == rootId } ?: return
        val previous = mutableState.value.replies[rootId] ?: ParagraphRepliesState(items = replyAccumulator(root).items)
        if (previous.loading || !previous.hasMore) return
        val requestGeneration = generation
        val nextPage = previous.page + 1
        updateReplies(rootId, previous.copy(loading = true, error = null))
        replyJobs[rootId] = viewModelScope.launch {
            try {
                val page = gateway.loadReplies(root, nextPage)
                if (generation != requestGeneration) return@launch
                val current = mutableState.value.replies[rootId] ?: return@launch
                val merged = replyAccumulator(root).append(page.items)
                val seenKeys = pagination.seenReplyPageKeys.getOrPut(rootId) { mutableSetOf() }
                val repeatedKey = page.pageKey.isNotBlank() && !seenKeys.add(page.pageKey)
                // 首次返回可能与主列表附带的回复预览重合，空过滤页则以原始页指纹判断推进。
                val progressed = if (page.items.isEmpty()) page.pageKey.isNotBlank()
                    else current.page < 0 || merged.size > current.items.size
                updateReplies(rootId, current.copy(
                    items = merged, page = nextPage, pageKey = page.pageKey,
                    hasMore = page.hasMore && !repeatedKey && progressed,
                    loading = false, error = null,
                ))
            } catch (error: CancellationException) {
                if (generation == requestGeneration && currentCoroutineContext().isActive) {
                    mutableState.value.replies[rootId]?.let { current ->
                        updateReplies(rootId, current.copy(loading = false, error = ParagraphReviewError.LOAD_FAILED))
                    }
                }
                throw error
            } catch (error: Exception) {
                logError("AppTag.ParagraphReviewViewModel loadReplies root=$rootId page=$nextPage", error)
                if (generation == requestGeneration) {
                    if (error is ReviewCardContextChangedException) {
                        revalidateDataIdentity(null)
                        return@launch
                    }
                    val current = mutableState.value.replies[rootId] ?: return@launch
                    updateReplies(rootId, current.copy(loading = false, error = ParagraphReviewError.LOAD_FAILED))
                }
            }
        }
    }

    private fun updateReplies(rootId: String, replies: ParagraphRepliesState) {
        mutableState.value = mutableState.value.copy(replies = mutableState.value.replies + (rootId to replies))
    }

    private fun replyAccumulator(root: ParagraphReviewItem) = pagination.replies.getOrPut(root.id) {
        ParagraphReviewItemAccumulator(root.replies)
    }

    /** 非相邻重复页也要停翻，恢复分类时必须连同历史页指纹一起恢复。 */
    private class FilterPagination {
        val seenPageKeys = mutableSetOf<String>()
        val seenReplyPageKeys = mutableMapOf<String, MutableSet<String>>()
        val items = ParagraphReviewItemAccumulator()
        val replies = mutableMapOf<String, ParagraphReviewItemAccumulator>()
    }

    private data class FilterSnapshot(val state: ParagraphReviewUiState, val pagination: FilterPagination)

    /** 已取消的分页由列表重新进入可见范围时接续，不恢复加载标记或临时弹层。 */
    private fun ParagraphReviewUiState.forFilterCache() = copy(
        loading = false,
        replies = if (replies.values.none { it.loading }) replies else replies.mapValues { (_, reply) ->
            if (reply.loading) reply.copy(loading = false) else reply
        },
        previewImage = null,
        selectedBadge = null,
        blockCandidate = null,
        showBlocks = false,
        showCloseDuration = false,
        showChapterOverview = false,
    )
}
