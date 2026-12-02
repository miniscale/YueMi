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
import io.legado.app.ui.book.read.paragraphReview.ParagraphAudioState
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewAction
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewCardSegment
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewListEntry
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewPullDismiss
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewUiState
import io.legado.app.ui.book.read.paragraphReview.paragraphReplyTarget
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewListProjector
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionShape
import io.legado.app.ui.widget.components.navigationBarBottomInset
import kotlinx.coroutines.flow.distinctUntilChanged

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
    // Overlay and audio changes do not affect rows or restart the pagination observer.
    val projector = remember { ParagraphReviewListProjector() }
    val entries = remember(state.items, state.replies, state.quote, state.quoteExpanded,
        state.loading, state.error, state.hasMore, state.page) { projector.project(state) }
    val latestEntries by rememberUpdatedState(entries)
    LaunchedEffect(listState) {
        snapshotFlow {
            val rows = latestEntries
            val layout = listState.layoutInfo
            // Check identity as well as index: a pending layout can still describe the old rows.
            if (layout.totalItemsCount == rows.size) layout.visibleItemsInfo.mapNotNull { visible ->
                rows.getOrNull(visible.index)?.takeIf { entry ->
                    entry.key == visible.key && (entry is ParagraphReviewListEntry.Footer || entry is ParagraphReviewListEntry.ReplyFooter)
                }
            } else emptyList()
        }.distinctUntilChanged().collect { visibleFooters ->
            visibleFooters.forEach { entry ->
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
                // Observe before child click/drag detectors; this observer never consumes pointer changes.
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
            // Read this state only inside the frame component: pixel scroll offsets must not recompose cards.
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
                        onToggleReplies = if (entry.hasToggle) ({ latestOnAction(ParagraphReviewAction.ToggleReplies(entry.item.id)) }) else null,
                        repliesExpanded = entry.expanded, segment = entry.segment,
                    )
                    is ParagraphReviewListEntry.Reply -> ParagraphReviewCard(
                        modifier = Modifier.padding(bottom = if (entry.segment == ParagraphReviewCardSegment.LAST)
                            AppDimens.paragraphReviewCardSpacing else 0.dp),
                        reviewItem = entry.item, isReply = true, replyTarget = paragraphReplyTarget(entry.item),
                        audioState = audioState, onAction = latestOnAction, onAudioClick = onAudioClick,
                        onAudioSeek = onAudioSeek, segment = entry.segment, rootIsGod = entry.rootIsGod,
                        repliesExpanded = entry.expanded,
                        onToggleReplies = if (entry.hasToggle) ({ latestOnAction(ParagraphReviewAction.ToggleReplies(entry.rootId)) }) else null,
                    )
                    is ParagraphReviewListEntry.ReplyToggle -> ParagraphReviewConversationSegment(
                        modifier = Modifier.padding(bottom = AppDimens.paragraphReviewCardSpacing),
                        segment = ParagraphReviewCardSegment.LAST, isGod = entry.rootIsGod,
                        expanded = false, onToggleReplies = null,
                    ) {
                        Box(Modifier.padding(start = AppDimens.paragraphReviewCardPadding + AppDimens.paragraphReviewReplyIndent,
                            end = AppDimens.paragraphReviewCardPadding, top = AppDimens.paragraphReviewContentSpacing,
                            bottom = AppDimens.paragraphReviewCardVerticalPadding)) {
                            ParagraphReviewReplyToggle(entry.count) {
                                latestOnAction(ParagraphReviewAction.ToggleReplies(entry.rootId))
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
private fun ParagraphReviewReplyToggle(count: Int, onAction: () -> Unit) {
    TextButton(modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.paragraphReviewTouchTarget),
        shape = composeActionShape(),
        colors = ButtonDefaults.textButtonColors(containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer),
        contentPadding = PaddingValues(horizontal = AppDimens.paragraphReviewReplyActionPadding,
            vertical = AppDimens.paragraphReviewFooterSpacing),
        onClick = onAction) {
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AppDimens.paragraphReviewIdentitySpacing)) {
            Text(stringResource(R.string.native_paragraph_review_replies, count))
            Image(Icons.Default.KeyboardArrowDown, contentDescription = null,
                colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(MaterialTheme.colorScheme.onSecondaryContainer))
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
