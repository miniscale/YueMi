package io.legado.app.ui.book.read.paragraphReview.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import io.legado.app.R
import io.legado.app.domain.model.ParagraphReviewItem
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewAction
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewError
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewUiState
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.composeActionShape
import io.legado.app.ui.widget.components.AppImage

private const val PARAGRAPH_GALLERY_MAX_COLUMNS = 3

/**
 * 配图分类专用的列表/九宫格切换：独占一行、等分宽度，避免窄屏或大字号挤压顶部筛选与菜单。
 * 两项都是 48dp 起的单选目标，选中状态和按钮角色由 selectable 语义提供。
 */
@Composable
internal fun ParagraphReviewGalleryModeSwitch(
    modifier: Modifier = Modifier,
    mode: ParagraphReviewGalleryMode,
    onModeSelected: (ParagraphReviewGalleryMode) -> Unit,
) {
    Row(
        modifier = modifier.fillMaxWidth()
            .padding(horizontal = AppDimens.screenPadding, vertical = AppDimens.paragraphReviewFooterSpacing)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(AppDimens.manageRowSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ParagraphReviewGalleryModeOption(
            modifier = Modifier.weight(1f),
            label = stringResource(R.string.paragraph_gallery_mode_list),
            selected = mode == ParagraphReviewGalleryMode.LIST,
            onClick = { onModeSelected(ParagraphReviewGalleryMode.LIST) },
        )
        ParagraphReviewGalleryModeOption(
            modifier = Modifier.weight(1f),
            label = stringResource(R.string.paragraph_gallery_mode_grid),
            selected = mode == ParagraphReviewGalleryMode.GRID,
            onClick = { onModeSelected(ParagraphReviewGalleryMode.GRID) },
        )
    }
}

@Composable
private fun ParagraphReviewGalleryModeOption(
    modifier: Modifier = Modifier, label: String, selected: Boolean, onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.heightIn(min = AppDimens.paragraphReviewTouchTarget)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        shape = composeActionShape(),
        color = if (selected) colors.secondaryContainer else colors.surface,
        contentColor = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant,
        border = BorderStroke(AppDimens.manageCardBorderWidth, colors.outlineVariant),
    ) {
        Box(
            modifier = Modifier.fillMaxWidth().padding(
                horizontal = AppDimens.paragraphReviewCardPadding,
                vertical = AppDimens.paragraphReviewFooterSpacing,
            ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 段评配图网格：按 visible 状态中的真实列表顺序惰性展示去重配图。
 *
 * 点击格子发送 [ParagraphReviewAction.PreviewImage]，底部的加载、重试按钮分别发送
 * [ParagraphReviewAction.LoadMore]、[ParagraphReviewAction.Retry]。组件自身不观察滚动、
 * 不自动请求下一页，避免本地筛选或屏蔽造成空页时连续拉取整个章节。
 *
 * @param modifier 宿主布局修饰符；传入 `Modifier.weight(1f)` 时由网格或状态区填满剩余高度。
 * @param state 调用方已完成本地筛选与屏蔽的 visible 状态；隐藏回复不会进入图集。
 * @param onAction 配图预览、手动加载下一页与失败重试的页面动作入口。
 */
@Composable
internal fun ParagraphReviewImageGrid(
    modifier: Modifier = Modifier,
    state: ParagraphReviewUiState,
    onAction: (ParagraphReviewAction) -> Unit,
) {
    val model = remember(
        state.items,
        state.replies,
        state.page,
        state.loading,
        state.error,
        state.hasMore,
    ) {
        paragraphReviewImageGridModel(state)
    }
    val rootModifier = modifier.fillMaxWidth()
        .padding(horizontal = AppDimens.screenPadding)
        .widthIn(min = AppDimens.paragraphReviewTouchTarget)
    when (model.phase) {
        ParagraphReviewImageGridPhase.CONTENT -> ParagraphReviewImageGridContent(rootModifier, model, onAction)
        ParagraphReviewImageGridPhase.LOADING,
        ParagraphReviewImageGridPhase.EMPTY,
        ParagraphReviewImageGridPhase.ERROR -> ParagraphReviewImageGridStatus(rootModifier, model, onAction)
    }
}

@Composable
private fun ParagraphReviewImageGridContent(
    modifier: Modifier, model: ParagraphReviewImageGridModel, onAction: (ParagraphReviewAction) -> Unit,
) {
    BoxWithConstraints(modifier = modifier) {
        val columns = paragraphReviewImageGridColumns(
            availableWidthDp = maxWidth.value,
            minimumCellWidthDp = AppDimens.paragraphReviewTouchTarget.value,
            spacingDp = AppDimens.manageRowSpacing.value,
            maxColumns = PARAGRAPH_GALLERY_MAX_COLUMNS,
        )
        val gridState = rememberLazyGridState()
        Box(Modifier.fillMaxSize()) {
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Fixed(columns),
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(AppDimens.manageRowSpacing),
                verticalArrangement = Arrangement.spacedBy(AppDimens.manageRowSpacing),
                contentPadding = PaddingValues(
                    top = AppDimens.paragraphReviewFooterSpacing,
                    // 回顶按钮占 48dp + 上下间距；底部预留同高再加一份间距，末行滚到底时不被覆盖或抢点击。
                    bottom = AppDimens.paragraphReviewTouchTarget + AppDimens.paragraphReviewFooterSpacing * 2,
                ),
            ) {
                itemsIndexed(
                    items = model.images,
                    key = { _, url -> url },
                    contentType = { _, _ -> "paragraph-gallery-image" },
                ) { index, url ->
                    ParagraphReviewImageCell(
                        index = index,
                        total = model.images.size,
                        url = url,
                        onAction = onAction,
                    )
                }
                if (model.footer != ParagraphReviewImageGridFooter.NONE) {
                    item(
                        key = "paragraph-gallery-footer",
                        span = { GridItemSpan(maxLineSpan) },
                        contentType = "paragraph-gallery-footer",
                    ) {
                        ParagraphReviewImageGridFooterContent(model.footer, model.error, onAction)
                    }
                }
            }
            if (gridState.canScrollBackward) {
                val backToTopLabel = stringResource(R.string.paragraph_gallery_back_to_top)
                FilledTonalIconButton(
                    onClick = { gridState.requestScrollToItem(0) },
                    modifier = Modifier.align(Alignment.BottomEnd)
                        .padding(AppDimens.paragraphReviewFooterSpacing)
                        .size(AppDimens.paragraphReviewTouchTarget),
                    shape = composeActionShape(),
                ) {
                    Icon(Icons.Default.KeyboardArrowUp, contentDescription = backToTopLabel)
                }
            }
        }
    }
}

@Composable
private fun ParagraphReviewImageCell(
    index: Int,
    total: Int,
    url: String,
    onAction: (ParagraphReviewAction) -> Unit,
) {
    val imageDescription = stringResource(R.string.paragraph_gallery_item_description, index + 1, total)
    val openImageLabel = stringResource(R.string.paragraph_gallery_open_image)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(composeActionShape())
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(role = Role.Button, onClickLabel = openImageLabel) {
                onAction(ParagraphReviewAction.PreviewImage(url))
            }
            // 点击节点统一朗读“第几张、共几张”，内部图片不重复成为独立焦点。
            .semantics(mergeDescendants = true) { contentDescription = imageDescription },
        contentAlignment = Alignment.Center,
    ) {
        AppImage(
            modifier = Modifier.fillMaxSize().clearAndSetSemantics {},
            model = url,
            contentDescription = null,
            placeholderRes = R.drawable.ic_image,
            errorRes = R.drawable.image_loading_error,
            contentScale = ContentScale.Crop,
        )
    }
}

@Composable
private fun ParagraphReviewImageGridStatus(
    modifier: Modifier, model: ParagraphReviewImageGridModel, onAction: (ParagraphReviewAction) -> Unit,
) {
    Column(
        modifier = modifier.fillMaxSize().padding(vertical = AppDimens.paragraphReviewCardVerticalPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(
            AppDimens.paragraphReviewContentSpacing,
            Alignment.CenterVertically,
        ),
    ) {
        when (model.phase) {
            ParagraphReviewImageGridPhase.LOADING -> ParagraphReviewImageGridMessage(
                text = stringResource(R.string.paragraph_gallery_loading),
                style = MaterialTheme.typography.bodyMedium,
            )
            ParagraphReviewImageGridPhase.EMPTY -> {
                ParagraphReviewImageGridMessage(
                    text = stringResource(R.string.paragraph_gallery_empty),
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (model.footer == ParagraphReviewImageGridFooter.LOAD_MORE) {
                    ParagraphReviewImageGridActionButton(
                        text = stringResource(R.string.paragraph_gallery_load_more),
                        onClick = { onAction(ParagraphReviewAction.LoadMore) },
                    )
                }
            }
            ParagraphReviewImageGridPhase.ERROR -> {
                ParagraphReviewImageGridErrorText(
                    error = model.error,
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (model.error != ParagraphReviewError.CONTEXT_INVALID) {
                    ParagraphReviewImageGridActionButton(
                        text = stringResource(R.string.paragraph_gallery_retry),
                        onClick = { onAction(ParagraphReviewAction.Retry) },
                    )
                }
            }
            ParagraphReviewImageGridPhase.CONTENT -> Unit
        }
    }
}

@Composable
private fun ParagraphReviewImageGridFooterContent(
    footer: ParagraphReviewImageGridFooter, error: ParagraphReviewError?, onAction: (ParagraphReviewAction) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = AppDimens.paragraphReviewFooterSpacing),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(AppDimens.paragraphReviewFooterSpacing),
    ) {
        when (footer) {
            ParagraphReviewImageGridFooter.NONE -> Unit
            ParagraphReviewImageGridFooter.LOADING_MORE -> ParagraphReviewImageGridMessage(
                text = stringResource(R.string.paragraph_gallery_loading_more),
                style = MaterialTheme.typography.bodySmall,
            )
            ParagraphReviewImageGridFooter.LOAD_MORE -> ParagraphReviewImageGridActionButton(
                text = stringResource(R.string.paragraph_gallery_load_more),
                onClick = { onAction(ParagraphReviewAction.LoadMore) },
            )
            ParagraphReviewImageGridFooter.END -> ParagraphReviewImageGridMessage(
                text = stringResource(R.string.paragraph_gallery_end),
                style = MaterialTheme.typography.bodySmall,
            )
            ParagraphReviewImageGridFooter.ERROR -> {
                ParagraphReviewImageGridErrorText(
                    error = error,
                    style = MaterialTheme.typography.bodySmall,
                )
                if (error != ParagraphReviewError.CONTEXT_INVALID) {
                    ParagraphReviewImageGridActionButton(
                        text = stringResource(R.string.paragraph_gallery_retry),
                        onClick = { onAction(ParagraphReviewAction.Retry) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ParagraphReviewImageGridMessage(text: String, style: TextStyle) {
    Text(
        text = text,
        modifier = Modifier.fillMaxWidth(),
        style = style,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun ParagraphReviewImageGridErrorText(error: ParagraphReviewError?, style: TextStyle) {
    val message = stringResource(
        if (error == ParagraphReviewError.CONTEXT_INVALID) {
            R.string.paragraph_gallery_context_invalid
        } else {
            R.string.paragraph_gallery_failed
        },
    )
    Text(
        text = message,
        modifier = Modifier.fillMaxWidth(),
        style = style,
        color = MaterialTheme.colorScheme.error,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun ParagraphReviewImageGridActionButton(text: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.heightIn(min = AppDimens.paragraphReviewTouchTarget),
        shape = composeActionShape(),
    ) {
        Text(text)
    }
}

@Preview(showBackground = true, widthDp = 360, heightDp = 420)
@Composable
private fun ParagraphReviewImageGridPreview() {
    LegadoTheme {
        ParagraphReviewImageGrid(
            state = ParagraphReviewUiState(
                items = listOf(
                    ParagraphReviewItem(id = "gallery-preview-1", imageUrl = "https://example.com/1.jpg"),
                    ParagraphReviewItem(id = "gallery-preview-2", imageUrl = "https://example.com/2.jpg"),
                    ParagraphReviewItem(id = "gallery-preview-3", imageUrl = "https://example.com/3.jpg"),
                ),
                page = 0,
                hasMore = true,
            ),
            onAction = {},
        )
    }
}
