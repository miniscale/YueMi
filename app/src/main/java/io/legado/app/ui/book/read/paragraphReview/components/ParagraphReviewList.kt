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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.snapshotFlow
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
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewListEntry
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewPullDismiss
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewUiState
import io.legado.app.ui.book.read.paragraphReview.paragraphReplyTarget
import io.legado.app.ui.book.read.paragraphReview.paragraphReviewPrefetchEntries
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewListProjector
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionShape
import io.legado.app.ui.widget.components.navigationBarBottomInset
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * 将段评状态投影成稳定 key 的惰性列表，并把可见分页尾行转换为加载事件。
 * 收起回复后只为本地点击恢复根评论锚点；下拉关闭仅观察列表到顶后的未消费位移，避免干扰列表滚动。
 */
@Composable
internal fun ParagraphReviewList(
    modifier: Modifier = Modifier,
    state: ParagraphReviewUiState,
    audioState: ParagraphAudioState,
    onAction: (ParagraphReviewAction) -> Unit,
    onAudioClick: (String) -> Unit,
    onAudioSeek: (Long) -> Unit,
) {
    val listState = rememberLazyListState()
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
                    latestOnAction(ParagraphReviewAction.Back)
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
    val onToggleReplies = { rootId: String ->
        collapseRequest.value = ParagraphReviewCollapseScrollRequest.create(rootId, state.filter, entries)
        latestOnAction(ParagraphReviewAction.ToggleReplies(rootId))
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
    LaunchedEffect(listState) {
        snapshotFlow {
            val rows = latestEntries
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
        }.distinctUntilChanged().collect { candidateFooters ->
            candidateFooters.forEach { entry ->
                when (entry) {
                    is ParagraphReviewListEntry.Footer -> if (!entry.loading && entry.hasMore && !entry.failed) {
                        latestOnAction(ParagraphReviewAction.LoadMore)
                    }
                    is ParagraphReviewListEntry.ReplyFooter -> if (!entry.state.loading && entry.state.hasMore && entry.state.error == null) {
                        latestOnAction(ParagraphReviewAction.MoreReplies(entry.rootId))
                    }
                    else -> Unit
                }
            }
        }
    }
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
            // 将该状态限制在卡片边框组件内读取，避免像素级滚动偏移触发评论卡片重组。
            val frameMotion = remember(listState, entry.key) {
                derivedStateOf {
                    !listState.isScrollInProgress && listState.layoutInfo.visibleItemsInfo.any { it.key == entry.key }
                }
            }
            CompositionLocalProvider(LocalParagraphReviewFrameMotion provides frameMotion) {
                when (entry) {
                    is ParagraphReviewListEntry.Quote -> ParagraphReviewQuote(
                        modifier = Modifier.padding(bottom = AppDimens.paragraphReviewCardSpacing),
                        quote = entry.text, expanded = entry.expanded,
                        onToggle = { latestOnAction(ParagraphReviewAction.ToggleQuote) },
                    )
                    is ParagraphReviewListEntry.Root -> ParagraphReviewCard(
                        modifier = Modifier.padding(bottom = if (entry.segment == ParagraphReviewCardSegment.SINGLE)
                            AppDimens.paragraphReviewCardSpacing else 0.dp),
                        reviewItem = entry.item, audioState = audioState, onAction = latestOnAction,
                        onAudioClick = onAudioClick, onAudioSeek = onAudioSeek,
                        onToggleReplies = if (entry.hasToggle) ({ onToggleReplies(entry.item.id) }) else null,
                        repliesExpanded = entry.expanded, segment = entry.segment,
                    )
                    is ParagraphReviewListEntry.Reply -> ParagraphReviewCard(
                        modifier = Modifier.padding(bottom = if (entry.segment == ParagraphReviewCardSegment.LAST)
                            AppDimens.paragraphReviewCardSpacing else 0.dp),
                        reviewItem = entry.item, isReply = true, replyTarget = paragraphReplyTarget(entry.item),
                        audioState = audioState, onAction = latestOnAction, onAudioClick = onAudioClick,
                        onAudioSeek = onAudioSeek, segment = entry.segment, rootIsGod = entry.rootIsGod,
                        repliesExpanded = entry.expanded,
                        onToggleReplies = if (entry.hasToggle) ({ onToggleReplies(entry.rootId) }) else null,
                    )
                    is ParagraphReviewListEntry.ReplyToggle -> ParagraphReviewConversationSegment(
                        modifier = Modifier.padding(bottom = AppDimens.paragraphReviewCardSpacing),
                        segment = ParagraphReviewCardSegment.LAST, isGod = entry.rootIsGod,
                        expanded = false, onToggleReplies = null,
                    ) {
                        Box(Modifier.padding(start = AppDimens.paragraphReviewCardPadding + AppDimens.paragraphReviewReplyIndent,
                            end = AppDimens.paragraphReviewCardPadding, top = AppDimens.paragraphReviewReplyToggleSpacing,
                            bottom = AppDimens.paragraphReviewReplyToggleSpacing)) {
                            ParagraphReviewReplyToggle(entry.count, entry.rootIsGod) {
                                onToggleReplies(entry.rootId)
                            }
                        }
                    }
                    is ParagraphReviewListEntry.ReplyFooter -> ParagraphReviewReplyFooter(
                        entry = entry, onAction = latestOnAction,
                    )
                    is ParagraphReviewListEntry.Footer -> Box(Modifier.padding(top = AppDimens.paragraphReviewCardSpacing)) {
                        if (entry.loading || entry.failed || entry.hasMore) {
                            ParagraphReviewLoadRow(loading = entry.loading, failed = entry.failed,
                                onLoad = { latestOnAction(ParagraphReviewAction.Retry) })
                        } else ParagraphReviewEndText(stringResource(if (entry.empty)
                            R.string.native_paragraph_review_empty else R.string.native_paragraph_review_end))
                    }
                }
            }
        }
    }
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
    onAction: (ParagraphReviewAction) -> Unit,
) {
    ParagraphReviewConversationSegment(
        modifier = Modifier.fillMaxWidth().padding(bottom = AppDimens.paragraphReviewCardSpacing),
        segment = ParagraphReviewCardSegment.LAST, isGod = entry.rootIsGod,
        expanded = true, onToggleReplies = null,
    ) {
        Box(Modifier.padding(horizontal = AppDimens.paragraphReviewCardPadding,
            vertical = AppDimens.paragraphReviewContentSpacing)) {
            if (entry.state.loading || entry.state.error != null || entry.state.hasMore) {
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
