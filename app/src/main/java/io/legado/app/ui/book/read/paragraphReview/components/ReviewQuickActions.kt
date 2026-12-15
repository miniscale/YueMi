package io.legado.app.ui.book.read.paragraphReview.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.lib.theme.eInkGrayscale
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewUiState
import io.legado.app.ui.book.read.paragraphReview.ReviewFocus
import io.legado.app.ui.book.read.paragraphReview.collapsedAnchor
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composePanelShape

internal val ReviewFocus.label: Int get() = when (this) {
    ReviewFocus.ALL -> R.string.review_focus_all
    ReviewFocus.GOD -> R.string.review_focus_god
    ReviewFocus.AUTHOR -> R.string.review_focus_author
    ReviewFocus.POPULAR -> R.string.review_focus_popular
}

/**
 * 筛选仅作用于当前面板，查看原文时保留滚动位置与展开状态。
 * [listState] 仅在列表可见时传入；为空时隐藏依赖列表位置的回到顶部与收起全部回复。
 */
@Composable
internal fun ReviewQuickActions(
    state: ParagraphReviewUiState,
    focus: ReviewFocus,
    listState: LazyListState?,
    onFocus: (ReviewFocus) -> Unit,
    onCollapse: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    var quote by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { menu = true }) {
            Icon(Icons.Default.FilterList, stringResource(R.string.review_tools),
                tint = if (focus == ReviewFocus.ALL) MaterialTheme.colorScheme.onSurfaceVariant
                else MaterialTheme.colorScheme.primary)
        }
        DropdownMenu(
            modifier = Modifier.eInkGrayscale(), expanded = menu, onDismissRequest = { menu = false },
            shape = composePanelShape(), containerColor = MaterialTheme.colorScheme.surface,
        ) {
            if (state.quote.isNotBlank()) {
                DropdownMenuItem(text = { Text(stringResource(R.string.review_show_quote)) }, onClick = {
                    menu = false
                    quote = true
                })
            }
            if (listState != null) {
                if (listState.canScrollBackward) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.review_jump_top)) }, onClick = {
                        menu = false
                        listState.requestScrollToItem(0)
                    })
                }
                if (state.replies.values.any { it.expanded }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.review_collapse_all)) }, onClick = {
                        menu = false
                        val anchor = state.collapsedAnchor(listState.firstVisibleItemIndex)
                        onCollapse()
                        if (anchor != null) listState.requestScrollToItem(anchor)
                    })
                }
            }
            HorizontalDivider()
            Text(stringResource(R.string.review_focus_hint),
                modifier = Modifier.padding(horizontal = AppDimens.screenPadding, vertical = AppDimens.manageRowSpacing),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ReviewFocus.entries.forEach { option ->
                if (option != focus) DropdownMenuItem(text = { Text(stringResource(option.label)) }, onClick = {
                    menu = false
                    onFocus(option)
                })
            }
        }
    }
    if (quote) {
        val close = { quote = false }
        BackHandler(onBack = close)
        AlertDialog(
            modifier = Modifier.eInkGrayscale(), shape = composePanelShape(), onDismissRequest = close,
            title = { Text(stringResource(R.string.native_paragraph_review_quote)) },
            text = { SelectionContainer(Modifier.verticalScroll(rememberScrollState())) { Text(state.quote) } },
            confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.close)) } },
        )
    }
}
