package io.legado.app.ui.book.read.paragraphReview.components

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import io.legado.app.R
import io.legado.app.domain.model.ReviewFilter
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewUiState
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionShape

@Composable
internal fun ParagraphReviewFilters(
    modifier: Modifier = Modifier,
    state: ParagraphReviewUiState,
    onFilter: (ReviewFilter) -> Unit,
) {
    Row(
        modifier = modifier.selectableGroup().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(AppDimens.paragraphReviewFilterSpacing),
    ) {
        ReviewFilter.entries.forEach { filter ->
            val selected = state.filter == filter
            val label = stringResource(when (filter) {
                ReviewFilter.ALL -> R.string.native_paragraph_review_all
                ReviewFilter.IMAGE -> R.string.native_paragraph_review_images
                ReviewFilter.AUDIO -> R.string.native_paragraph_review_audio
            })
            val count = when (filter) {
                ReviewFilter.ALL -> state.total
                ReviewFilter.IMAGE -> state.imageCount
                ReviewFilter.AUDIO -> state.audioCount
            }
            Column(
                modifier = Modifier.widthIn(min = AppDimens.paragraphReviewTouchTarget)
                    .heightIn(min = AppDimens.paragraphReviewTouchTarget)
                    .selectable(selected = selected, role = Role.Tab, onClick = { onFilter(filter) }),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = if (count == null) label else {
                        stringResource(R.string.native_paragraph_review_count, label, count)
                    },
                    modifier = Modifier.padding(bottom = AppDimens.paragraphReviewFilterLabelBottomSpacing),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (selected) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // 固定指示条占位，切换筛选时文字基线与相邻标签的位置保持不变。
                Spacer(
                    modifier = Modifier.size(
                        width = AppDimens.paragraphReviewFilterUnderlineWidth,
                        height = AppDimens.paragraphReviewFilterUnderlineHeight,
                    ).background(
                        color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                        shape = composeActionShape(),
                    ),
                )
            }
        }
    }
}
