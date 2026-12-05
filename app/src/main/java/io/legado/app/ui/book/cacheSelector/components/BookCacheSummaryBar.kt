package io.legado.app.ui.book.cacheSelector.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.domain.model.BookCacheGroup
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionShape
import io.legado.app.ui.theme.pageAccentColor
import io.legado.app.utils.ConvertUtils

/** 汇总始终显示全局选择，批量选择只作用于当前分组和搜索结果。 */
@Composable
internal fun BookCacheSummaryBar(
    groups: List<BookCacheGroup>,
    selectedGroupId: Long?,
    query: String,
    searchVisible: Boolean,
    selectedCount: Int,
    totalSize: Long,
    visibleCount: Int,
    visibleAllSelected: Boolean,
    onGroupClick: (Long?) -> Unit,
    onQueryChange: (String) -> Unit,
    onToggleVisibleClick: () -> Unit,
    onClearClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AppDimens.screenPadding),
        verticalArrangement = Arrangement.spacedBy(AppDimens.manageCardTitleSpacing)
    ) {
        if (searchVisible || query.isNotEmpty()) {
            BookCacheSearchField(query = query, onQueryChange = onQueryChange)
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(AppDimens.panelRowTrailingSpacing)) {
            item(key = "all") {
                FilterChip(
                    selected = selectedGroupId == null,
                    onClick = { onGroupClick(null) },
                    shape = composeActionShape(),
                    label = { Text(stringResource(R.string.bcs_all_groups)) }
                )
            }
            items(groups, key = { it.groupId }) { group ->
                FilterChip(
                    selected = selectedGroupId == group.groupId,
                    onClick = { onGroupClick(group.groupId) },
                    shape = composeActionShape(),
                    label = { Text(group.groupName) }
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.bcs_selected_count, selectedCount),
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    text = stringResource(R.string.bcs_total_size, ConvertUtils.formatFileSize(totalSize)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TextButton(onClick = onClearClick) {
                Text(stringResource(R.string.bcs_clear_selection))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.bcs_visible_count, visibleCount),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            TextButton(onClick = onToggleVisibleClick, enabled = visibleCount > 0) {
                Text(
                    stringResource(
                        if (visibleAllSelected) R.string.bcs_deselect_visible
                        else R.string.bcs_select_visible
                    )
                )
            }
        }
    }
}

@Composable
private fun BookCacheSearchField(query: String, onQueryChange: (String) -> Unit) {
    val accentColor = pageAccentColor()
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        shape = composeActionShape(),
        textStyle = MaterialTheme.typography.bodyMedium,
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
        label = { Text(stringResource(R.string.bcs_search_hint)) },
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = accentColor,
            focusedLeadingIconColor = accentColor,
            cursorColor = accentColor
        )
    )
}
