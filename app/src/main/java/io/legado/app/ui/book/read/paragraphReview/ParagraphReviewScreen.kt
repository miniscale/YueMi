package io.legado.app.ui.book.read.paragraphReview

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.widget.components.image.AppImagePreviewDialog
import io.legado.app.ui.book.read.paragraphReview.components.ParagraphReviewBadgeDialog
import io.legado.app.ui.book.read.paragraphReview.components.ParagraphReviewFilters
import io.legado.app.ui.book.read.paragraphReview.components.ParagraphReviewList
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.composePanelShape

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ParagraphReviewScreen(
    modifier: Modifier = Modifier,
    state: ParagraphReviewUiState,
    audioState: ParagraphAudioState,
    onAction: (ParagraphReviewAction) -> Unit,
    onAudioClick: (String) -> Unit,
    onAudioSeek: (Long) -> Unit,
    settingsActions: @Composable () -> Unit = {},
) {
    val latestOnAction = rememberUpdatedState(onAction)
    val swipeThreshold = with(LocalDensity.current) { AppDimens.paragraphReviewSwipeDismissDistance.toPx() }
    val swipeDismiss = remember(swipeThreshold) { ParagraphReviewSwipeDismiss(swipeThreshold) }
    val panelShape = composePanelShape().copy(
        bottomStart = CornerSize(0.dp),
        bottomEnd = CornerSize(0.dp),
    )
    CompositionLocalProvider(LocalRippleConfiguration provides null) {
        Surface(
            modifier = modifier.fillMaxSize().pointerInput(swipeDismiss) {
                // Descendant audio seek/badge/tab scroll consumes first; a cancelled drag never closes the panel.
                detectHorizontalDragGestures(
                    onDragStart = { swipeDismiss.reset() },
                    onHorizontalDrag = { change, amount ->
                        change.consume()
                        swipeDismiss.drag(amount)
                    },
                    onDragEnd = {
                        if (swipeDismiss.release()) latestOnAction.value(ParagraphReviewAction.Back)
                    },
                    onDragCancel = { swipeDismiss.reset() },
                )
            },
            shape = panelShape,
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = if (AppConfig.isEInkMode) AppDimens.paragraphReviewSheetElevationEInk
                else AppDimens.paragraphReviewCardShadowElevation,
        ) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.paragraphReviewTouchTarget)
                        .padding(horizontal = AppDimens.screenPadding),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ParagraphReviewFilters(
                        modifier = Modifier.weight(1f),
                        state = state,
                        onFilter = { onAction(ParagraphReviewAction.Filter(it)) },
                    )
                    settingsActions()
                    if (state.supportsLegacyFallback) {
                        TextButton(
                            onClick = { onAction(ParagraphReviewAction.OpenLegacy) },
                            modifier = Modifier.heightIn(min = AppDimens.paragraphReviewTouchTarget),
                        ) {
                            Text(stringResource(R.string.native_paragraph_review_legacy), maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                key(state.filter) {
                    ParagraphReviewList(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        state = state,
                        audioState = audioState,
                        onAction = onAction,
                        onAudioClick = onAudioClick,
                        onAudioSeek = onAudioSeek,
                    )
                }
            }
        }
        state.previewImage?.let { url ->
            val imageUrls = remember(state.items, state.replies) { paragraphReviewGallery(state) }
            AppImagePreviewDialog(
                imageUrl = url,
                imageUrls = imageUrls,
                onDismiss = { onAction(ParagraphReviewAction.DismissImage) },
            )
        }
        state.selectedBadge?.let { badge ->
            ParagraphReviewBadgeDialog(badge = badge, onDismiss = { onAction(ParagraphReviewAction.DismissBadge) })
        }
    }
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
