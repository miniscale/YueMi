package io.legado.app.ui.book.read.paragraphReview

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.MutableState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.domain.model.ReviewFilter
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.widget.components.image.AppImagePreviewDialog
import io.legado.app.ui.book.read.paragraphReview.components.ParagraphReviewBadgeDialog
import io.legado.app.ui.book.read.paragraphReview.components.ParagraphReviewFilters
import io.legado.app.ui.book.read.paragraphReview.components.ParagraphReviewGalleryMode
import io.legado.app.ui.book.read.paragraphReview.components.ParagraphReviewGalleryModeSwitch
import io.legado.app.ui.book.read.paragraphReview.components.ParagraphReviewImageGrid
import io.legado.app.ui.book.read.paragraphReview.components.ParagraphReviewList
import io.legado.app.ui.book.read.paragraphReview.components.ParagraphAudioPlaybackBar
import io.legado.app.ui.book.read.paragraphReview.components.ReviewQuickActions
import io.legado.app.ui.book.read.paragraphReview.components.ReviewFocusBanner
import io.legado.app.ui.book.read.paragraphReview.components.ReviewExpired
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.composeActionShape
import io.legado.app.ui.theme.composePanelShape

/** 组织段评筛选、列表/配图网格及预览浮层；右滑关闭仅在完整手势结束且达到阈值时触发。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ParagraphReviewScreen(
    modifier: Modifier = Modifier,
    state: ParagraphReviewUiState,
    audioState: ParagraphAudioState,
    onAction: (ParagraphReviewAction) -> Unit,
    onAudioClick: (String) -> Unit,
    onAudioSeek: (Long) -> Unit,
    onStopAudio: () -> Unit = {},
    continuousEnabled: Boolean = false,
    onContinuousChange: (Boolean) -> Unit = {},
    onVisibleStateChange: (ParagraphReviewUiState) -> Unit = {},
    hiddenRoots: Boolean = false,
    manualReplies: Set<String> = emptySet(),
    chapterNavigation: @Composable () -> Unit = {},
    settingsActions: @Composable () -> Unit = {},
    // 行 identity（根评论与各主评下的回复各自唯一）到收藏主键。
    favoriteKeys: Map<String, String> = emptyMap(),
    favoriteBusy: Boolean = false,
) {
    val latestOnAction = rememberUpdatedState(onAction)
    val swipeThreshold = with(LocalDensity.current) { AppDimens.paragraphReviewSwipeDismissDistance.toPx() }
    val swipeDismiss = remember(swipeThreshold) { ParagraphReviewSwipeDismiss(swipeThreshold) }
    val panelShape = composePanelShape().copy(
        bottomStart = CornerSize(0.dp),
        bottomEnd = CornerSize(0.dp),
    )
    // 每个分类只保存界面位置，评论和分页由 ViewModel 持有。切换身份时一并丢弃旧位置。
    val tab = key(state.dataEpoch) { rememberTabPosition(state.filter) }
    var focus by tab.focus
    val rows = remember(state.items, focus) { focus.applyTo(state).items }
    val visible = if (focus == ReviewFocus.ALL) state else state.copy(items = rows)
    val activeList = if (focus == ReviewFocus.ALL) tab.original else tab.filtered
    val visibleAudioTracks = remember(visible.items, visible.replies) { paragraphAudioTracks(visible) }
    val latestOnVisibleStateChange by rememberUpdatedState(onVisibleStateChange)
    // 列表焦点筛选与屏蔽投影共同决定实际可见项，队列只在变化时随之重算。
    LaunchedEffect(visible.items, visible.replies, visible.dataEpoch, visible.filter, focus) {
        latestOnVisibleStateChange(visible)
    }
    val changeFocus: (ReviewFocus) -> Unit = { next ->
        if (next != focus) {
            onStopAudio()
            if (next != ReviewFocus.ALL) tab.filtered.requestScrollToItem(0)
            focus = next
        }
    }
    val invalid = state.error == ParagraphReviewError.CONTEXT_INVALID
    val galleryModeAvailable = state.filter == ReviewFilter.IMAGE && !invalid
    // 列表滚动位置由 tab 持有；换段、换筛选或失效时展示方式回到默认列表。
    var galleryMode by rememberSaveable(state.dataEpoch, state.filter, invalid) {
        mutableStateOf(ParagraphReviewGalleryMode.LIST)
    }
    val showingGallery = galleryModeAvailable && galleryMode == ParagraphReviewGalleryMode.GRID
    // 九宫格菜单不持有列表状态，避免隐藏列表专属操作误改锚点；网格回顶由网格内部处理。
    // 九宫格只替换内容视图：保存列表子树的可恢复 UI 状态（如长评展开），列表位置仍由 tab 持有。
    // 换段或失效时重建持有器，避免旧会话的保存状态跨段恢复。
    val listStateHolder = key(state.dataEpoch, invalid) { rememberSaveableStateHolder() }
    val listStateProviderKey = "${state.filter.name}:${focus.name}"
    // 段评面板统一不显示按压阴影，筛选通过常驻指示条反馈选中状态。
    CompositionLocalProvider(LocalRippleConfiguration provides null) {
        Surface(
            modifier = modifier.fillMaxSize().pointerInput(swipeDismiss) {
                // 子组件的音频定位、徽章与标签滚动优先消费手势；取消拖动时不关闭面板。
                detectHorizontalDragGestures(
                    onDragStart = { swipeDismiss.reset() },
                    onHorizontalDrag = { change, amount ->
                        change.consume()
                        swipeDismiss.drag(amount)
                    },
                    onDragEnd = {
                        if (swipeDismiss.release()) {
                            latestOnAction.value(ParagraphReviewAction.Dismiss(ParagraphReviewDismiss.RIGHT))
                        }
                    },
                    onDragCancel = { swipeDismiss.reset() },
                )
            },
            shape = panelShape,
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = if (AppConfig.isEInkMode) AppDimens.paragraphReviewSheetElevationEInk
                else AppDimens.paragraphReviewCardShadowElevation,
        ) {
            // 设置菜单负责前台身份校验，必须留在分类作用域外。
            Column(Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.paragraphReviewTouchTarget)
                        .padding(start = AppDimens.screenPadding, end = AppDimens.paragraphReviewContentSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ParagraphReviewFilters(
                        modifier = Modifier.weight(1f),
                        state = state,
                        onFilter = { onAction(ParagraphReviewAction.Filter(it)) },
                    )
                    if (!invalid && state.items.isNotEmpty()) {
                        ReviewQuickActions(
                            state = visible, focus = focus,
                            listState = if (showingGallery) null else activeList,
                            onFocus = changeFocus,
                            onCollapse = {
                                onStopAudio()
                                onAction(ParagraphReviewAction.CollapseAll)
                            },
                        )
                    }
                    settingsActions()
                    FilledTonalIconButton(
                        onClick = { onAction(ParagraphReviewAction.Back) },
                        shape = composeActionShape(),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                        ),
                    ) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.close))
                    }
                }
                if (invalid) {
                    ReviewExpired { onAction(ParagraphReviewAction.Back) }
                } else {
                    if (visibleAudioTracks.isNotEmpty() || audioState.url != null || continuousEnabled) {
                        ParagraphAudioPlaybackBar(
                            audioState = audioState,
                            continuousEnabled = continuousEnabled,
                            onContinuousChange = onContinuousChange,
                            onAudioClick = onAudioClick,
                            onStopAudio = onStopAudio,
                        )
                    }
                    chapterNavigation()
                    if (focus != ReviewFocus.ALL) {
                        ReviewFocusBanner(focus, rows.size, state.items.size) { changeFocus(ReviewFocus.ALL) }
                    }
                    if (galleryModeAvailable) {
                        ParagraphReviewGalleryModeSwitch(
                            mode = galleryMode,
                            onModeSelected = { galleryMode = it },
                        )
                    }
                    if (showingGallery) {
                        key(state.dataEpoch, state.filter, focus) {
                            ParagraphReviewImageGrid(
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                state = visible,
                                onAction = onAction,
                            )
                        }
                    } else {
                        key(state.dataEpoch, state.filter, focus) {
                            listStateHolder.SaveableStateProvider(listStateProviderKey) {
                                ParagraphReviewList(
                                    modifier = Modifier.weight(1f).fillMaxWidth(),
                                    listState = activeList,
                                    localFilter = focus != ReviewFocus.ALL || hiddenRoots,
                                    blockedEmpty = hiddenRoots && state.items.isEmpty(),
                                    manualReplies = manualReplies,
                                    state = visible,
                                    audioState = audioState,
                                    onAction = onAction,
                                    onAudioClick = onAudioClick,
                                    onAudioSeek = onAudioSeek,
                                    favoriteKeys = favoriteKeys,
                                    favoriteBusy = favoriteBusy,
                                )
                            }
                        }
                    }
                }
                state.previewImage?.let { url ->
                    val imageUrls = remember(rows, state.replies) { paragraphReviewGallery(visible) }
                    AppImagePreviewDialog(
                        imageUrl = url,
                        imageUrls = imageUrls,
                        onDismiss = { onAction(ParagraphReviewAction.DismissImage) },
                    )
                }
            }
        }
        state.selectedBadge?.let { badge ->
            ParagraphReviewBadgeDialog(badge = badge, onDismiss = { onAction(ParagraphReviewAction.DismissBadge) })
        }
    }
}

private class ReviewTabPosition(
    val focus: MutableState<ReviewFocus>,
    val original: LazyListState,
    val filtered: LazyListState,
)

@Composable
private fun rememberTabPosition(selected: ReviewFilter): ReviewTabPosition {
    var current: ReviewTabPosition? = null
    for (filter in ReviewFilter.entries) {
        val position = key(filter) {
            val focus = rememberSaveable { mutableStateOf(ReviewFocus.ALL) }
            val original = rememberLazyListState()
            val filtered = rememberLazyListState()
            remember { ReviewTabPosition(focus, original, filtered) }
        }
        if (filter == selected) current = position
    }
    return checkNotNull(current)
}

@Preview(showBackground = true)
@Composable
private fun ParagraphReviewScreenPreview() {
    LegadoTheme {
        ParagraphReviewScreen(
            state = ParagraphReviewUiState(hasMore = false),
            audioState = ParagraphAudioState(),
            onAction = {},
            onAudioClick = {},
            onAudioSeek = {},
        )
    }
}
