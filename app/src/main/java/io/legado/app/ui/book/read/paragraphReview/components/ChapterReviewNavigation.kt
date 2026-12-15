package io.legado.app.ui.book.read.paragraphReview.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import io.legado.app.R
import io.legado.app.model.ChapterReviewEntry
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionShape
import io.legado.app.ui.widget.components.dialog.AppAdaptiveDialog

/** 翻段始终跟随阅读顺序，排序仅供用户打开总览时使用。 */
internal class ChapterReviewNavigationUiState(
    entries: List<ChapterReviewEntry>, currentId: String, busy: Boolean,
) {
    private val index = if (busy) -1 else entries.indexOfFirst { it.id == currentId }
    val previous = entries.getOrNull(index - 1)
    val next = if (index >= 0) entries.getOrNull(index + 1) else null
    val canBrowse = !busy && entries.isNotEmpty()
    val hasCounts = entries.any { it.count != null }
    val overview by lazy { if (hasCounts) entries.sortedByDescending { it.count } else entries }
}

@Composable
internal fun ChapterReviewNavigation(
    entries: List<ChapterReviewEntry>,
    currentId: String,
    busy: Boolean,
    onSelect: (ChapterReviewEntry) -> Unit,
) {
    if (entries.isEmpty() || entries.size == 1 && entries.first().id == currentId) return
    val state = remember(entries, currentId, busy) { ChapterReviewNavigationUiState(entries, currentId, busy) }
    var showOverview by rememberSaveable(currentId) { mutableStateOf(false) }
    val title = stringResource(if (state.hasCounts) R.string.chapter_review_hot else R.string.chapter_review_overview)
    Row(Modifier.fillMaxWidth().padding(horizontal = AppDimens.screenPadding), verticalAlignment = Alignment.CenterVertically) {
        IconButton(enabled = state.previous != null, onClick = { state.previous?.let(onSelect) }) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.chapter_review_previous))
        }
        TextButton(
            modifier = Modifier.weight(1f).heightIn(min = AppDimens.paragraphReviewTouchTarget),
            enabled = state.canBrowse, shape = composeActionShape(), onClick = { showOverview = true },
        ) {
            Text(if (busy) stringResource(R.string.loading) else "$title · ${paragraphLabel(currentId)}",
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(enabled = state.next != null, onClick = { state.next?.let(onSelect) }) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.chapter_review_next))
        }
    }
    if (showOverview && state.canBrowse) {
        AppAdaptiveDialog(
            title = title, onDismiss = { showOverview = false },
            buttons = {
                TextButton(onClick = { showOverview = false }, shape = composeActionShape()) {
                    Text(stringResource(R.string.close))
                }
            },
        ) {
            LazyColumn {
                items(state.overview, key = { it.id }) { entry ->
                    val current = entry.id == currentId
                    Column(
                        Modifier.fillMaxWidth().heightIn(min = AppDimens.paragraphReviewTouchTarget)
                            .semantics { selected = current }.clickable {
                                showOverview = false
                                if (!current) onSelect(entry)
                            }.padding(vertical = AppDimens.paragraphReviewContentSpacing),
                    ) {
                        val label = paragraphLabel(entry.id)
                        val count = entry.count?.let { stringResource(R.string.chapter_review_count, it) }
                        val marker = if (current) stringResource(R.string.chapter_review_current) else null
                        Text(listOfNotNull(marker, label, count).joinToString(" · "),
                            color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelLarge)
                        if (entry.excerpt.isNotBlank()) Text(entry.excerpt, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun paragraphLabel(id: String): String = when (id) {
    "-1" -> stringResource(R.string.chapter_review_title)
    "-10" -> stringResource(R.string.chapter_review_author)
    "0" -> stringResource(R.string.chapter_review_chapter)
    else -> stringResource(R.string.chapter_review_paragraph, id)
}
