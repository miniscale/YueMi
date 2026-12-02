package io.legado.app.ui.book.read.paragraphReview.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens

@Composable
internal fun ParagraphReviewLoadRow(
    modifier: Modifier = Modifier,
    loading: Boolean,
    failed: Boolean,
    onLoad: () -> Unit,
) {
    Column(
        modifier.fillMaxWidth().padding(AppDimens.manageCardPadding),
        verticalArrangement = Arrangement.spacedBy(AppDimens.manageRowSpacing),
        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
    ) {
        if (loading) {
            Text(stringResource(R.string.native_paragraph_review_loading))
        } else {
            if (failed) {
                Text(stringResource(R.string.native_paragraph_review_failed), color = MaterialTheme.colorScheme.error)
            }
            if (failed) TextButton(onClick = onLoad) {
                Text(stringResource(R.string.native_paragraph_review_retry))
            }
        }
    }
}
