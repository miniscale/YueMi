package io.legado.app.ui.book.cacheSelector

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.legado.app.ui.book.cacheSelector.components.BookCacheList
import io.legado.app.ui.book.cacheSelector.components.BookCacheSelectorBottomBar
import io.legado.app.ui.book.cacheSelector.components.BookCacheSelectorTopBar
import io.legado.app.ui.book.cacheSelector.components.BookCacheSummaryBar
import io.legado.app.ui.theme.pageAccentColor
import io.legado.app.ui.widget.components.AppScaffold

/** 缓存备份范围选择页，筛选仅改变可见书籍，不改变其他分组的选择。 */
@Composable
fun BookCacheSelectorScreen(
    viewModel: BookCacheSelectorViewModel = viewModel(factory = BookCacheSelectorViewModelFactory),
    onBackClick: () -> Unit,
    onSaveClick: () -> Unit,
    onExportClick: () -> Unit,
    onHelpClick: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val bookItems by viewModel.bookItems.collectAsStateWithLifecycle()
    val selectedCount by viewModel.selectedCount.collectAsStateWithLifecycle()
    val totalSelectedSize by viewModel.totalSelectedSize.collectAsStateWithLifecycle()
    val groups by viewModel.groups.collectAsStateWithLifecycle()
    var searchKey by rememberSaveable { mutableStateOf("") }
    var searchVisible by rememberSaveable { mutableStateOf(false) }
    var selectedGroupId by rememberSaveable { mutableStateOf<Long?>(null) }
    val listState = rememberLazyListState()
    val accentColor = pageAccentColor()
    val visibleBookItems = remember(bookItems, groups, selectedGroupId, searchKey) {
        viewModel.filterBookCacheItems(bookItems, selectedGroupId, searchKey)
    }
    LaunchedEffect(selectedGroupId, searchKey) { listState.scrollToItem(0) }
    LaunchedEffect(groups) {
        if (selectedGroupId != null && groups.none { it.groupId == selectedGroupId }) {
            selectedGroupId = null
        }
    }

    AppScaffold(
        topBar = {
            BookCacheSelectorTopBar(
                onBackClick = onBackClick,
                onSearchClick = {
                    if (searchVisible || searchKey.isNotEmpty()) {
                        searchKey = ""
                        searchVisible = false
                    } else {
                        searchVisible = true
                    }
                },
                onHelpClick = onHelpClick
            )
        },
        bottomBar = {
            BookCacheSelectorBottomBar(
                canSave = uiState is BookCacheSelectorUiState.Idle,
                canExport = uiState is BookCacheSelectorUiState.Idle && selectedCount > 0,
                onSaveClick = onSaveClick,
                onExportClick = onExportClick
            )
        }
    ) { paddingValues ->
        Box(Modifier.fillMaxSize().padding(paddingValues)) {
            when (val state = uiState) {
                BookCacheSelectorUiState.Idle -> BookCacheList(
                    bookItems = visibleBookItems,
                    listState = listState,
                    onToggleSelect = { viewModel.toggleSelect(it.book) }
                ) {
                    BookCacheSummaryBar(
                        groups = groups,
                        selectedGroupId = selectedGroupId,
                        query = searchKey,
                        searchVisible = searchVisible,
                        selectedCount = selectedCount,
                        totalSize = totalSelectedSize,
                        visibleCount = visibleBookItems.size,
                        visibleAllSelected = viewModel.isAllSelected(visibleBookItems),
                        onGroupClick = { selectedGroupId = it },
                        onQueryChange = { searchKey = it },
                        onToggleVisibleClick = {
                            val books = visibleBookItems.map { it.book }
                            if (viewModel.isAllSelected(visibleBookItems)) {
                                viewModel.deselectBooks(books)
                            } else {
                                viewModel.selectBooks(books)
                            }
                        },
                        onClearClick = viewModel::deselectAll
                    )
                }
                BookCacheSelectorUiState.Loading -> CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.Center),
                    color = accentColor
                )
                is BookCacheSelectorUiState.Exporting -> Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator(color = accentColor)
                    Text(state.message, style = MaterialTheme.typography.bodyMedium)
                }
                is BookCacheSelectorUiState.Error -> Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(text = state.message, color = MaterialTheme.colorScheme.error)
                    androidx.compose.material3.TextButton(onClick = viewModel::loadBooks) {
                        Text(androidx.compose.ui.res.stringResource(io.legado.app.R.string.retry))
                    }
                }
            }
        }
    }
}
