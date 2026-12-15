package io.legado.app.ui.book.read.paragraphReview.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.book.read.paragraphReview.ParagraphAudioState
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewAction
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewCardSegment
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewCollapseScrollRequest
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewDismiss
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewListEntry
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewPullDismiss
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewUiState
import io.legado.app.ui.book.read.paragraphReview.paragraphReplyTarget
import io.legado.app.ui.book.read.paragraphReview.paragraphReviewPrefetchEntries
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewListProjector
import io.legado.app.ui.book.read.paragraphReview.reviewFavoriteIdentity
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionShape
import io.legado.app.ui.widget.components.navigationBarBottomInset
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 将段评状态投影成稳定 key 的惰性列表，并把可见分页尾行转换为加载事件。
 * 收起回复后只为本地点击恢复根评论锚点；下拉关闭仅观察列表到顶后的未消费位移，避免干扰列表滚动。
 */
@Composable
internal fun ParagraphReviewList(
    modifier: Modifier = Modifier,
    listState: LazyListState,
    localFilter: Boolean,
    blockedEmpty: Boolean = false,
    manualReplies: Set<String> = emptySet(),
    state: ParagraphReviewUiState,
    audioState: ParagraphAudioState,
    onAction: (ParagraphReviewAction) -> Unit,
    onAudioClick: (String) -> Unit,
    onAudioSeek: (Long) -> Unit,
    // 当前定位下条目 id -> 收藏主键；主键参与匹配，避免不同书章的同 id 评论误亮。
    favoriteKeys: Map<String, String> = emptyMap(),
    favoriteBusy: Boolean = false,
) {
    val rowGate = remember(listState) { Mutex() }
    val latestOnAction by rememberUpdatedState(onAction)
    val threshold = with(LocalDensity.current) { AppDimens.paragraphReviewPullDismissDistance.toPx() }
    val pull = remember(threshold) { ParagraphReviewPullDismiss(threshold) }
    val dismissScroll = remember(listState, pull) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y != 0f) {
                    pull.beginDrag(!listState.canScrollBackward)
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput) {
                    pull.scroll(consumed.y, available.y, !listState.canScrollBackward)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (pull.release()) {
                    latestOnAction(ParagraphReviewAction.Dismiss(ParagraphReviewDismiss.DOWN))
                    return available
                }
                return Velocity.Zero
            }
        }
    }
    // 遮罩层与音频状态不会改变列表行，因此不纳入投影键；分页观察器通过 latestEntries 获取最新行。
    val projector = remember { ParagraphReviewListProjector() }
    val entries = remember(state.items, state.replies, state.quote, state.quoteExpanded,
        state.loading, state.error, state.hasMore, state.page) { projector.project(state) }
    val latestEntries by rememberUpdatedState(entries)
    val collapseRequest = remember { mutableStateOf<ParagraphReviewCollapseScrollRequest?>(null) }
    val onToggleReplies = remember(state.filter) {
        val filter = state.filter
        { rootId: String ->
            collapseRequest.value = ParagraphReviewCollapseScrollRequest.create(rootId, filter, latestEntries)
            latestOnAction(ParagraphReviewAction.ToggleReplies(rootId))
        }
    }
    val pendingCollapse = collapseRequest.value
    SideEffect {
        if (pendingCollapse != null &&
            (pendingCollapse.filter != state.filter || pendingCollapse.entries !== entries)
        ) {
            pendingCollapse.targetIndex(entries, state.filter)?.let { index ->
                // 回复行删除后原滚动锚点已失效；在新行重新测量时同步锚定到根评论。
                listState.requestScrollToItem(index)
            }
            collapseRequest.value = null
        }
    }
    ObserveReviewPagination(listState, localFilter, manualReplies, { latestEntries }, { latestOnAction(it) })
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxWidth().pointerInput(pull) {
            awaitEachGesture {
                // 在子项点击与拖动检测器之前观察手势，但不消费指针事件，避免拦截子项交互。
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                pull.reset()
                pull.beginDrag(!listState.canScrollBackward)
            }
        }.nestedScroll(dismissScroll),
        contentPadding = PaddingValues(start = AppDimens.screenPadding, end = AppDimens.screenPadding,
            top = 0.dp, bottom = AppDimens.screenPadding + navigationBarBottomInset),
        verticalArrangement = Arrangement.Top,
    ) {
        items(items = entries, key = { it.key }, contentType = { it.contentType }) { entry ->
            val manual = if (entry is ParagraphReviewListEntry.ReplyFooter) entry.rootId in manualReplies else localFilter
            ParagraphReviewRow(entry, listState, rowGate, manual, blockedEmpty, audioState.forItem(entry), latestOnAction,
                onAudioClick, onAudioSeek, onToggleReplies, favoriteKeys, favoriteBusy)
        }
    }
}

@Composable
private fun ObserveReviewPagination(
    listState: LazyListState,
    localFilter: Boolean,
    manualReplies: Set<String>,
    latestEntries: () -> List<ParagraphReviewListEntry>,
    onAction: (ParagraphReviewAction) -> Unit,
) {
    LaunchedEffect(listState, localFilter, manualReplies) {
        snapshotFlow {
            val rows = latestEntries()
            val layout = listState.layoutInfo
            // 同时核对 key 与索引：待完成的布局信息仍可能对应旧列表中的同一索引。
            if (layout.totalItemsCount == rows.size) {
                val visibleFooters = layout.visibleItemsInfo.mapNotNull { visible ->
                    rows.getOrNull(visible.index)?.takeIf { entry ->
                        entry.key == visible.key && (entry is ParagraphReviewListEntry.Footer || entry is ParagraphReviewListEntry.ReplyFooter)
                    }
                }
                val lastVisible = layout.visibleItemsInfo.lastOrNull()
                // 不等到底才发请求；只向前看三行，回复与主列表仍遵守原有 loading/error 门禁。
                visibleFooters + if (lastVisible != null) {
                    paragraphReviewPrefetchEntries(rows, lastVisible.index, lastVisible.key)
                } else emptyList()
            } else emptyList()
        }.collect { candidateFooters ->
            candidateFooters.forEach { entry ->
                when (entry) {
                    // 本地筛选无命中时不能让尾行自动连续请求整章，改为用户明确翻页。
                    is ParagraphReviewListEntry.Footer -> if (!localFilter && !entry.loading && entry.hasMore && !entry.failed) {
                        onAction(ParagraphReviewAction.LoadMore)
                    }
                    is ParagraphReviewListEntry.ReplyFooter -> if (entry.rootId !in manualReplies &&
                        !entry.state.loading && entry.state.hasMore && entry.state.error == null) {
                        onAction(ParagraphReviewAction.MoreReplies(entry.rootId))
                    }
                    else -> Unit
                }
            }
        }
    }
}

/** 首屏和滑动中的新行先排版文字，图片和选择区域在可见后分帧补齐。 */
internal val LocalParagraphReviewDeferred = compositionLocalOf { false }

private val idleAudio = ParagraphAudioState()

/** 进度轮询只更新关联配音行。其他行沿用同一份空闲状态，避免整个视口跟着刷新。 */
private fun ParagraphAudioState.forItem(entry: ParagraphReviewListEntry): ParagraphAudioState {
    val audioUrl = when (entry) {
        is ParagraphReviewListEntry.Root -> entry.item.audioUrl
        is ParagraphReviewListEntry.Reply -> entry.item.audioUrl
        else -> null
    }
    return if (audioUrl != null && (audioUrl == url || audioUrl == failedUrl)) this else idleAudio
}

@Composable
private fun ParagraphReviewRow(
    entry: ParagraphReviewListEntry,
    listState: LazyListState,
    rowGate: Mutex,
    localFilter: Boolean,
    blockedEmpty: Boolean,
    audioState: ParagraphAudioState,
    onAction: (ParagraphReviewAction) -> Unit,
    onAudioClick: (String) -> Unit,
    onAudioSeek: (Long) -> Unit,
    onToggleReplies: (String) -> Unit,
    favoriteKeys: Map<String, String>,
    favoriteBusy: Boolean,
) {
    when (entry) {
        is ParagraphReviewListEntry.Root -> ReviewRowContent(listState, rowGate, entry.key) {
            ParagraphReviewCard(
                modifier = Modifier.padding(bottom = if (entry.segment == ParagraphReviewCardSegment.SINGLE)
                    AppDimens.paragraphReviewCardSpacing else 0.dp),
                reviewItem = entry.item, audioState = audioState, onAction = onAction,
                onAudioClick = onAudioClick, onAudioSeek = onAudioSeek,
                onToggleReplies = if (entry.hasToggle) ({ onToggleReplies(entry.item.id) }) else null,
                repliesExpanded = entry.expanded, segment = entry.segment,
                isFavorite = favoriteKeys[reviewFavoriteIdentity(entry.item.id, null)] != null,
                favoriteBusy = favoriteBusy,
            )
        }
        is ParagraphReviewListEntry.Reply -> ReviewRowContent(listState, rowGate, entry.key) {
            ParagraphReviewCard(
                modifier = Modifier.padding(bottom = if (entry.segment == ParagraphReviewCardSegment.LAST)
                    AppDimens.paragraphReviewCardSpacing else 0.dp),
                reviewItem = entry.item, isReply = true, replyTarget = paragraphReplyTarget(entry.item),
                audioState = audioState, onAction = onAction, onAudioClick = onAudioClick,
                onAudioSeek = onAudioSeek, segment = entry.segment, rootIsGod = entry.rootIsGod,
                repliesExpanded = entry.expanded,
                onToggleReplies = if (entry.hasToggle) ({ onToggleReplies(entry.rootId) }) else null,
                isFavorite = favoriteKeys[reviewFavoriteIdentity(entry.item.id, entry.rootId)] != null,
                favoriteBusy = favoriteBusy,
                favoriteRootId = entry.rootId,
            )
        }
        is ParagraphReviewListEntry.Quote -> ParagraphReviewQuote(
            modifier = Modifier.padding(bottom = AppDimens.paragraphReviewCardSpacing),
            quote = entry.text, expanded = entry.expanded,
            onToggle = { onAction(ParagraphReviewAction.ToggleQuote) },
        )
        is ParagraphReviewListEntry.ReplyToggle -> ParagraphReviewConversationSegment(
            modifier = Modifier.padding(bottom = AppDimens.paragraphReviewCardSpacing),
            segment = ParagraphReviewCardSegment.LAST, isGod = entry.rootIsGod,
            expanded = false, onToggleReplies = null,
        ) {
            Box(Modifier.padding(start = AppDimens.paragraphReviewCardPadding + AppDimens.paragraphReviewReplyIndent,
                end = AppDimens.paragraphReviewCardPadding, top = AppDimens.paragraphReviewReplyToggleSpacing,
                bottom = AppDimens.paragraphReviewReplyToggleSpacing)) {
                ParagraphReviewReplyToggle(entry.count, entry.rootIsGod) { onToggleReplies(entry.rootId) }
            }
        }
        is ParagraphReviewListEntry.ReplyFooter -> ParagraphReviewReplyFooter(entry, localFilter, onAction)
        is ParagraphReviewListEntry.Footer -> Box(Modifier.padding(top = AppDimens.paragraphReviewCardSpacing)) {
            if (localFilter && !entry.loading && !entry.failed) {
                ReviewFocusFooter(entry, blockedEmpty) { onAction(ParagraphReviewAction.LoadMore) }
            } else if (entry.loading || entry.failed || entry.hasMore) {
                ParagraphReviewLoadRow(loading = entry.loading, failed = entry.failed,
                    onLoad = { onAction(ParagraphReviewAction.Retry) })
            } else ParagraphReviewEndText(stringResource(if (entry.empty)
                R.string.native_paragraph_review_empty else R.string.native_paragraph_review_end))
        }
    }
}

/**
 * 列表共用一个等待下一帧的入口，每帧最多放行一条新评论，避免停稳时整屏同时创建图片请求。
 * 恢复滑动或离开视口会取消排队。已放行的行保持完整，直到列表槽位复用。
 */
@Composable
private fun ReviewRowContent(
    listState: LazyListState,
    rowGate: Mutex,
    rowKey: String,
    content: @Composable () -> Unit,
) {
    var pending by remember(listState, rowKey) { mutableStateOf(true) }
    val frameMotion = remember(listState, rowKey) {
        derivedStateOf {
            !listState.isScrollInProgress && listState.layoutInfo.visibleItemsInfo.any { it.key == rowKey }
        }
    }
    if (pending && frameMotion.value) {
        LaunchedEffect(rowGate, rowKey) {
            rowGate.withLock {
                withFrameNanos { }
                if (frameMotion.value) pending = false
            }
        }
    }
    CompositionLocalProvider(
        LocalParagraphReviewFrameMotion provides frameMotion,
        LocalParagraphReviewDeferred provides pending,
        content = content,
    )
}

@Composable
private fun ParagraphReviewReplyToggle(count: Int, rootIsGod: Boolean, onAction: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val useGodColor = rootIsGod && !AppConfig.isEInkMode
    val containerColor = if (useGodColor) colors.tertiaryContainer else colors.surface
    val contentColor = if (useGodColor) colors.onTertiaryContainer else colors.onSurface
    TextButton(modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.paragraphReviewTouchTarget),
        shape = composeActionShape(),
        colors = ButtonDefaults.textButtonColors(containerColor = containerColor,
            contentColor = contentColor),
        contentPadding = PaddingValues(horizontal = AppDimens.paragraphReviewReplyActionPadding,
            vertical = 0.dp),
        onClick = onAction) {
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AppDimens.paragraphReviewIdentitySpacing)) {
            Text(stringResource(R.string.native_paragraph_review_replies, count))
            Image(Icons.Default.KeyboardArrowDown, contentDescription = null,
                colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(contentColor))
        }
    }
}

@Composable
private fun ParagraphReviewReplyFooter(
    entry: ParagraphReviewListEntry.ReplyFooter,
    manual: Boolean,
    onAction: (ParagraphReviewAction) -> Unit,
) {
    ParagraphReviewConversationSegment(
        modifier = Modifier.fillMaxWidth().padding(bottom = AppDimens.paragraphReviewCardSpacing),
        segment = ParagraphReviewCardSegment.LAST, isGod = entry.rootIsGod,
        expanded = true, onToggleReplies = null,
    ) {
        Box(Modifier.padding(horizontal = AppDimens.paragraphReviewCardPadding,
            vertical = AppDimens.paragraphReviewContentSpacing)) {
            if (manual && entry.state.hasMore && !entry.state.loading && entry.state.error == null) {
                TextButton(onClick = { onAction(ParagraphReviewAction.MoreReplies(entry.rootId)) },
                    shape = composeActionShape()) { Text(stringResource(R.string.review_focus_load)) }
            } else if (entry.state.loading || entry.state.error != null || entry.state.hasMore) {
                ParagraphReviewLoadRow(loading = entry.state.loading, failed = entry.state.error != null,
                    onLoad = { onAction(ParagraphReviewAction.MoreReplies(entry.rootId)) })
            } else ParagraphReviewEndText(stringResource(if (entry.empty)
                R.string.native_paragraph_review_reply_empty else R.string.native_paragraph_review_reply_end))
        }
    }
}

@Composable
private fun ParagraphReviewEndText(text: String) {
    Text(text, modifier = Modifier.fillMaxWidth().padding(vertical = AppDimens.paragraphReviewFooterSpacing),
        textAlign = TextAlign.Center,
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
