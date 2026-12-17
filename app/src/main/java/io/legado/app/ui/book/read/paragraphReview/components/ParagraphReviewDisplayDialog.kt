package io.legado.app.ui.book.read.paragraphReview.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewDisplay
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionShape
import io.legado.app.ui.widget.components.dialog.AppAdaptiveDialog
import kotlin.math.roundToInt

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
        contentButtonSpacing = AppDimens.paragraphReviewDialogContentButtonSpacing,
        bottomPadding = AppDimens.paragraphReviewDialogBottomPadding,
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
                    value = display.heightPercent,
                    minValue = ParagraphReviewDisplay.MIN_HEIGHT,
                    maxValue = ParagraphReviewDisplay.MAX_HEIGHT,
                    step = 5,
                    valueSuffix = stringResource(R.string.paragraph_display_unit_percent),
                    valueLabel = if (display.heightPercent == 100) stringResource(R.string.full_screen)
                        else stringResource(R.string.paragraph_display_percent, display.heightPercent),
                ) { onChange(display.copy(heightPercent = it)) }
            }
            DisplayOption(
                label = stringResource(R.string.paragraph_display_font_offset),
                value = display.fontDelta,
                minValue = ParagraphReviewDisplay.MIN_FONT_DELTA,
                maxValue = ParagraphReviewDisplay.MAX_FONT_DELTA,
                valueSuffix = stringResource(R.string.paragraph_display_unit_sp),
            ) { onChange(display.copy(fontDelta = it, fontSizeSp = null)) }
            val baseFontSizeSp = MaterialTheme.typography.bodyLarge.fontSize.value.roundToInt()
            CustomFontSizeInput(
                value = display.fontSizeSp
                    ?: (baseFontSizeSp + display.fontDelta).coerceIn(MIN_FONT_SIZE_SP, MAX_FONT_SIZE_SP),
                onChange = { fontSize ->
                    onChange(display.copy(fontDelta = 0, fontSizeSp = fontSize))
                },
            )
            DisplayOption(
                label = stringResource(R.string.paragraph_display_line_spacing),
                value = display.lineDelta,
                minValue = ParagraphReviewDisplay.MIN_LINE_DELTA,
                maxValue = ParagraphReviewDisplay.MAX_LINE_DELTA,
                step = 2,
                valueSuffix = stringResource(R.string.paragraph_display_unit_sp),
            ) { onChange(display.copy(lineDelta = it)) }
            DisplayOption(
                label = stringResource(R.string.paragraph_display_letter_spacing),
                value = display.letterDelta,
                minValue = ParagraphReviewDisplay.MIN_LETTER_DELTA,
                maxValue = ParagraphReviewDisplay.MAX_LETTER_DELTA,
                valueSuffix = stringResource(R.string.paragraph_display_unit_sp),
            ) { onChange(display.copy(letterDelta = it)) }
            DisplayOption(
                label = stringResource(R.string.paragraph_display_review_spacing),
                value = display.cardSpacingDp,
                minValue = ParagraphReviewDisplay.MIN_CARD_SPACING_DP,
                maxValue = ParagraphReviewDisplay.MAX_CARD_SPACING_DP,
                step = 4,
                valueSuffix = stringResource(R.string.paragraph_display_unit_dp),
                valueLabel = stringResource(R.string.paragraph_display_dp, display.cardSpacingDp),
            ) { onChange(display.copy(cardSpacingDp = it)) }
            DisplayOption(
                label = stringResource(R.string.paragraph_display_collapse),
                value = display.collapseLines,
                minValue = ParagraphReviewDisplay.MIN_COLLAPSE_LINES,
                maxValue = ParagraphReviewDisplay.MAX_COLLAPSE_LINES,
                step = 1,
                valueSuffix = "",
                valueLabel = if (display.collapseLines == 0) stringResource(R.string.paragraph_display_no_collapse)
                    else stringResource(R.string.paragraph_display_lines, display.collapseLines),
            ) { onChange(display.copy(collapseLines = it)) }
        }
    }
}

@Composable
private fun CustomFontSizeInput(
    value: Int,
    onChange: (Int) -> Unit,
) {
    var draft by rememberSaveable(value) { mutableStateOf(value.toString()) }
    var hadFocus by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    fun applyDraft() {
        draft.toIntOrNull()?.takeIf { it in MIN_FONT_SIZE_SP..MAX_FONT_SIZE_SP }?.let(onChange)
    }
    val invalid = draft.isEmpty() || draft.toIntOrNull()?.let {
        it !in MIN_FONT_SIZE_SP..MAX_FONT_SIZE_SP
    } != false
    OutlinedTextField(
        value = draft,
        onValueChange = { input ->
                if (input.length <= 3 && input.all { it in '0'..'9' }) draft = input
        },
        modifier = Modifier.fillMaxWidth().onFocusChanged {
            if (it.isFocused) hadFocus = true
            else if (hadFocus) {
                hadFocus = false
                applyDraft()
            }
        },
        label = { Text(stringResource(R.string.paragraph_display_custom_font_size)) },
        supportingText = {
            Text(stringResource(
                if (invalid) R.string.paragraph_display_custom_font_size_range
                else R.string.paragraph_display_custom_font_size_hint,
            ))
        },
        isError = invalid,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = {
            focusManager.clearFocus()
        }),
    )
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
    value: Int,
    minValue: Int,
    maxValue: Int,
    step: Int = 1,
    valueSuffix: String = "",
    valueLabel: String = if (value == 0) stringResource(R.string.paragraph_display_default)
        else stringResource(R.string.paragraph_display_offset, value),
    onChange: (Int) -> Unit,
) {
    var draft by rememberSaveable(value) { mutableStateOf(value.toString()) }
    var hadFocus by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val parsed = draft.toIntOrNull()
    val valid = parsed != null && parsed in minValue..maxValue
    fun commitDraft() {
        if (valid) parsed?.let(onChange)
    }
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = AppDimens.paragraphReviewTouchTarget),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(valueLabel, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        OutlinedTextField(
            value = draft,
            onValueChange = { input ->
                if (input.length <= 3 && input.all { it == '-' || it in '0'..'9' }) draft = input
            },
            modifier = Modifier.width(AppDimens.paragraphReviewDisplayInputWidth).onFocusChanged {
                if (it.isFocused) hadFocus = true
                else if (hadFocus) {
                    hadFocus = false
                    commitDraft()
                }
            }.semantics { contentDescription = label },
            isError = !valid,
            supportingText = {
                if (!valid) {
                    Text(stringResource(R.string.paragraph_display_value_range, minValue, maxValue))
                }
            },
            singleLine = true,
            suffix = { if (valueSuffix.isNotEmpty()) Text(valueSuffix, style = MaterialTheme.typography.labelSmall) },
            keyboardOptions = KeyboardOptions(
                keyboardType = if (minValue < 0) KeyboardType.NumberSigned else KeyboardType.Number,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = {
                commitDraft()
                focusManager.clearFocus()
            }),
        )
        IconButton(enabled = value > minValue, onClick = { onChange((value - step).coerceAtLeast(minValue)) }) {
            Icon(Icons.Filled.Remove, stringResource(R.string.paragraph_display_decrease, label, valueLabel))
        }
        IconButton(enabled = value < maxValue, onClick = { onChange((value + step).coerceAtMost(maxValue)) }) {
            Icon(Icons.Filled.Add, stringResource(R.string.paragraph_display_increase, label, valueLabel))
        }
    }
}

private const val MIN_FONT_SIZE_SP = ParagraphReviewDisplay.MIN_FONT_SIZE_SP
private const val MAX_FONT_SIZE_SP = ParagraphReviewDisplay.MAX_FONT_SIZE_SP
