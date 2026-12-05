package io.legado.app.ui.book.cacheSelector.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.ui.book.cacheSelector.BookCacheItem
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.pageAccentColor
import io.legado.app.ui.widget.components.VerticalScrollbar

@Composable
internal fun BookCacheList(
    bookItems: List<BookCacheItem>,
    listState: LazyListState,
    onToggleSelect: (BookCacheItem) -> Unit,
    header: @Composable () -> Unit
) {
    val accentColor = pageAccentColor()
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(vertical = AppDimens.screenPadding),
            verticalArrangement = Arrangement.spacedBy(AppDimens.panelRowTrailingSpacing)
        ) {
            // 筛选与汇总一起滚动，短窗口或大字号下仍能到达书籍列表。
            item(key = "filters") { header() }
            if (bookItems.isEmpty()) {
                item(key = "empty") {
                    Text(
                        text = stringResource(R.string.bcs_no_matching_books),
                        modifier = Modifier.fillMaxWidth().padding(AppDimens.screenPadding),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            items(bookItems, key = { it.book.bookUrl }) { bookItem ->
                Box(Modifier.padding(horizontal = AppDimens.screenPadding)) {
                    BookCacheItemCard(
                        item = bookItem,
                        onToggleSelect = { onToggleSelect(bookItem) },
                        accentColor = accentColor
                    )
                }
            }
        }
        VerticalScrollbar(state = listState, modifier = Modifier.align(Alignment.CenterEnd))
    }
}
