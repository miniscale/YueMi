package io.legado.app.ui.book.read.paragraphReview.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import io.legado.app.R
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewListEntry
import io.legado.app.ui.book.read.paragraphReview.ReviewFocus
import io.legado.app.ui.theme.AppDimens

@Composable
internal fun ReviewFocusBanner(focus: ReviewFocus, count: Int, loaded: Int, onClear: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = AppDimens.screenPadding), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.review_focus_result, stringResource(focus.label), count, loaded),
            modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        IconButton(onClick = onClear) { Icon(Icons.Default.Close, stringResource(R.string.review_focus_all)) }
    }
}

@Composable
internal fun ReviewFocusFooter(entry: ParagraphReviewListEntry.Footer, blockedEmpty: Boolean, onMore: () -> Unit) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (entry.empty) Text(stringResource(if (blockedEmpty) R.string.review_block_empty else R.string.review_focus_empty))
        if (entry.hasMore) {
            TextButton(onClick = onMore) { Text(stringResource(R.string.review_focus_load)) }
        } else if (!entry.empty) Text(stringResource(R.string.review_focus_end))
    }
}

@Composable
internal fun ReviewExpired(onBack: () -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(AppDimens.screenPadding),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Text(stringResource(R.string.review_context_expired))
        TextButton(onClick = onBack) { Text(stringResource(R.string.review_return_to_book)) }
    }
}
