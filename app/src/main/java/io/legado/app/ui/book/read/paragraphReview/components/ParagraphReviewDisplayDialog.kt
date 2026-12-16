package io.legado.app.ui.book.read.paragraphReview.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import io.legado.app.R
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewDisplay
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionShape
import io.legado.app.ui.widget.components.dialog.AppAdaptiveDialog

/** 使用离散步进，墨水屏也能直接点按调整，不必拖动滑块反复刷新列表。 */
@Composable
internal fun ParagraphReviewDisplayDialog(
    modifier: Modifier = Modifier,
    display: ParagraphReviewDisplay,
    showHeight: Boolean,
    onChange: (ParagraphReviewDisplay) -> Unit,
    onDismiss: () -> Unit,
) {
    val defaults = if (showHeight) ParagraphReviewDisplay() else ParagraphReviewDisplay(heightPercent = display.heightPercent)
    AppAdaptiveDialog(
        modifier = modifier,
        title = stringResource(R.string.paragraph_display_title),
        onDismiss = onDismiss,
        buttons = {
            TextButton(onClick = { onChange(defaults) }, enabled = display != defaults, shape = composeActionShape()) {
                Text(stringResource(R.string.restore_default))
            }
            TextButton(onClick = onDismiss, shape = composeActionShape()) { Text(stringResource(R.string.close)) }
        },
    ) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(AppDimens.paragraphReviewContentSpacing),
        ) {
            Text(
                text = stringResource(R.string.paragraph_display_preview),
                style = display.bodyStyle(isReply = false),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            HorizontalDivider()
            DisplayToggle(
                label = stringResource(R.string.paragraph_display_continuous_navigation),
                checked = display.showContinuousNavigation,
            ) { onChange(display.copy(showContinuousNavigation = it)) }
            DisplayToggle(
                label = stringResource(R.string.paragraph_display_chapter_overview),
                checked = display.showChapterOverview,
            ) { onChange(display.copy(showChapterOverview = it)) }
            if (showHeight) {
                DisplayOption(
                    label = stringResource(R.string.paragraph_display_height),
                    options = ParagraphReviewDisplay.heights,
                    value = display.heightPercent,
                    valueLabel = if (display.heightPercent == 100) stringResource(R.string.full_screen)
                        else stringResource(R.string.paragraph_display_percent, display.heightPercent),
                ) { onChange(display.copy(heightPercent = it)) }
            }
            DisplayOption(
                label = stringResource(R.string.text_size),
                options = ParagraphReviewDisplay.fonts,
                value = display.fontDelta,
            ) { onChange(display.copy(fontDelta = it)) }
            DisplayOption(
                label = stringResource(R.string.paragraph_display_line_spacing),
                options = ParagraphReviewDisplay.lines,
                value = display.lineDelta,
            ) { onChange(display.copy(lineDelta = it)) }
            DisplayOption(
                label = stringResource(R.string.paragraph_display_letter_spacing),
                options = ParagraphReviewDisplay.letters,
                value = display.letterDelta,
            ) { onChange(display.copy(letterDelta = it)) }
            DisplayOption(
                label = stringResource(R.string.paragraph_display_collapse),
                options = ParagraphReviewDisplay.collapseOptions,
                value = display.collapseLines,
                valueLabel = if (display.collapseLines == 0) stringResource(R.string.paragraph_display_no_collapse)
                    else stringResource(R.string.paragraph_display_lines, display.collapseLines),
            ) { onChange(display.copy(collapseLines = it)) }
        }
    }
}

@Composable
private fun DisplayToggle(
    label: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.paragraphReviewTouchTarget)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun DisplayOption(
    modifier: Modifier = Modifier,
    label: String,
    options: List<Int>,
    value: Int,
    valueLabel: String = if (value == 0) stringResource(R.string.paragraph_display_default)
        else stringResource(R.string.paragraph_display_offset, value),
    onChange: (Int) -> Unit,
) {
    val index = options.indexOf(value)
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = AppDimens.paragraphReviewTouchTarget),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(valueLabel, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(enabled = index > 0, onClick = { onChange(options[index - 1]) }) {
            Icon(Icons.Filled.Remove, stringResource(R.string.paragraph_display_decrease, label, valueLabel))
        }
        IconButton(enabled = index < options.lastIndex, onClick = { onChange(options[index + 1]) }) {
            Icon(Icons.Filled.Add, stringResource(R.string.paragraph_display_increase, label, valueLabel))
        }
    }
}
