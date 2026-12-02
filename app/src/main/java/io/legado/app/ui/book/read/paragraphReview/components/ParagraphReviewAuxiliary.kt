package io.legado.app.ui.book.read.paragraphReview.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.layout.ContentScale
import io.legado.app.ui.widget.components.AppImage
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import io.legado.app.R
import io.legado.app.domain.model.ParagraphReviewBadge
import io.legado.app.lib.theme.eInkGrayscale
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionShape
import io.legado.app.ui.theme.composePanelShape

@Composable
internal fun ParagraphReviewQuote(
    modifier: Modifier = Modifier,
    quote: String,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val actionLabel = stringResource(if (expanded) R.string.native_paragraph_review_collapse_quote
        else R.string.native_paragraph_review_expand_quote)
    val quoteState = stringResource(if (expanded) R.string.native_paragraph_review_quote_expanded
        else R.string.native_paragraph_review_quote_collapsed)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = composePanelShape(),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(AppDimens.manageCardBorderWidth, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Surface(
            modifier = Modifier.padding(AppDimens.paragraphReviewQuotePaddingVertical)
                .semantics(mergeDescendants = true) { stateDescription = quoteState }
                // The review surface intentionally suppresses pressed shadows; retain native click semantics.
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null,
                    onClickLabel = actionLabel, onClick = onToggle),
            shape = composeActionShape(),
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
        ) {
            Row(
                Modifier.height(IntrinsicSize.Min).heightIn(min = AppDimens.paragraphReviewTouchTarget),
                horizontalArrangement = Arrangement.spacedBy(AppDimens.paragraphReviewQuotePaddingHorizontal),
            ) {
                Surface(Modifier.width(AppDimens.paragraphReviewQuoteRailWidth).fillMaxHeight(),
                    color = MaterialTheme.colorScheme.primary, shape = composeActionShape()) {}
                SelectionContainer(modifier = Modifier.weight(1f)) {
                    Text(quote, modifier = Modifier.padding(
                        top = AppDimens.paragraphReviewQuotePaddingVertical,
                        bottom = AppDimens.paragraphReviewQuotePaddingVertical,
                        end = AppDimens.paragraphReviewQuotePaddingHorizontal),
                        maxLines = if (expanded) Int.MAX_VALUE else AppDimens.PARAGRAPH_REVIEW_QUOTE_COLLAPSED_LINES,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
internal fun ParagraphReviewBadgeDialog(
    badge: ParagraphReviewBadge,
    onDismiss: () -> Unit,
) {
    val imageUrl = badge.imageUrl?.takeIf(String::isNotBlank)
    BackHandler(onBack = onDismiss)
    AlertDialog(
        modifier = Modifier.eInkGrayscale(),
        shape = composePanelShape(),
        onDismissRequest = onDismiss,
        // Artwork includes its own lettering; only text-only titles need a separate heading.
        title = if (imageUrl == null) {
            { SelectionContainer {
                Text(badge.name.ifBlank { stringResource(R.string.native_paragraph_review_badge_title) })
            } }
        } else null,
        text = {
            Column(
                Modifier.heightIn(max = AppDimens.paragraphReviewBadgeDescriptionMaxHeight)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(AppDimens.paragraphReviewContentSpacing),
            ) {
                imageUrl?.let { image ->
                    AppImage(
                        modifier = Modifier.fillMaxWidth().height(AppDimens.paragraphReviewBadgeDetailImageHeight),
                        model = image, contentDescription = badge.name,
                        contentScale = ContentScale.Fit,
                    )
                }
                SelectionContainer {
                    Text(badge.description.ifBlank { stringResource(R.string.native_paragraph_review_badge_no_description) },
                        style = MaterialTheme.typography.bodyLarge)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) {
            Text(stringResource(R.string.native_paragraph_review_badge_close))
        } },
    )
}
