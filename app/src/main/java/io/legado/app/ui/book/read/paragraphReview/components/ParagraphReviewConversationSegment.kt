package io.legado.app.ui.book.read.paragraphReview.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.remember
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewCardSegment
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composePanelShape

/** Adjacent lazy rows share one continuous outline, without composing an entire reply thread. */
@Composable
internal fun ParagraphReviewConversationSegment(
    modifier: Modifier = Modifier,
    segment: ParagraphReviewCardSegment,
    isGod: Boolean,
    expanded: Boolean,
    onToggleReplies: (() -> Unit)?,
    content: @Composable () -> Unit,
) {
    val top = segment == ParagraphReviewCardSegment.FIRST || segment == ParagraphReviewCardSegment.SINGLE
    val bottom = segment == ParagraphReviewCardSegment.LAST || segment == ParagraphReviewCardSegment.SINGLE
    val panel = composePanelShape()
    val square = CornerSize(0.dp)
    val shape = panel.copy(topStart = if (top) panel.topStart else square,
        topEnd = if (top) panel.topEnd else square,
        bottomStart = if (bottom) panel.bottomStart else square,
        bottomEnd = if (bottom) panel.bottomEnd else square)
    val colors = MaterialTheme.colorScheme
    val borderColor = if (isGod) colors.tertiary else colors.outlineVariant
    val toggleLabel = stringResource(if (expanded) R.string.native_paragraph_review_collapse_replies
        else R.string.native_paragraph_review_expand_replies)
    val description = stringResource(if (expanded) R.string.native_paragraph_review_replies_expanded
        else R.string.native_paragraph_review_replies_collapsed)
    Surface(
        modifier = modifier.semantics {
            isTraversalGroup = true
            if (onToggleReplies != null) stateDescription = description
        }.then(if (onToggleReplies != null) Modifier.clickable(interactionSource = remember { MutableInteractionSource() },
            indication = null, onClickLabel = toggleLabel, onClick = onToggleReplies)
            else Modifier).drawWithCache {
            val width = AppDimens.manageCardBorderWidth.toPx()
            val extraTop = if (top) 0f else width * 2
            val extraBottom = if (bottom) 0f else width * 2
            val outline = shape.createOutline(Size(size.width, size.height + extraTop + extraBottom), layoutDirection, this)
            onDrawWithContent {
                drawContent()
                clipRect {
                    translate(top = -extraTop) { drawOutline(outline, borderColor, style = Stroke(width * 2)) }
                }
            }
        },
        shape = shape,
        color = if (isGod && !AppConfig.isEInkMode) colors.tertiaryContainer else colors.surface,
        content = content,
    )
}
