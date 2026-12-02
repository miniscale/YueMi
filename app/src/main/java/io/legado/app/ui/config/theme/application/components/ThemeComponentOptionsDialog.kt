package io.legado.app.ui.config.theme.application.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import io.legado.app.R
import io.legado.app.lib.theme.eInkGrayscale
import io.legado.app.ui.theme.AppDimens

enum class ThemeComponentPurpose { IMPORT, APPLY, DELETE }

data class ThemeComponentDialogOptions(
    val purpose: ThemeComponentPurpose = ThemeComponentPurpose.IMPORT,
    val bubbleAvailable: Boolean = true,
    val cardStyleAvailable: Boolean = true,
    val onSelectionChange: ((ThemeComponentSelection) -> Unit)? = null,
    val onPreview: ((ThemeComponentSelection) -> Unit)? = null,
)

/** 导入只入库；应用独立确认，只有显式选择恢复默认才 Reset。 */
@Composable
fun ThemeComponentOptionsDialog(
    title: String,
    selection: ThemeComponentSelection,
    onConfirm: (ThemeComponentSelection) -> Unit,
    onDismissRequest: () -> Unit,
    options: ThemeComponentDialogOptions = ThemeComponentDialogOptions(),
) {
    var current by remember(selection) { mutableStateOf(selection) }
    fun update(value: ThemeComponentSelection) {
        current = value
        options.onSelectionChange?.invoke(value)
    }
    val applying = options.purpose == ThemeComponentPurpose.APPLY
    AlertDialog(
        modifier = Modifier.eInkGrayscale(),
        onDismissRequest = onDismissRequest,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(AppDimens.manageRowSpacing),
            ) {
                if (options.purpose != ThemeComponentPurpose.DELETE) {
                    Text(
                        text = stringResource(if (applying) R.string.application_theme_reader_apply_hint
                            else R.string.application_theme_reader_import_hint),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (applying && options.cardStyleAvailable) {
                    TextButton(onClick = { update(ThemeComponentSelection.onlyCardStyle()) }) {
                        Text(stringResource(R.string.application_theme_reader_card_only))
                    }
                }
                options.onPreview?.let { preview ->
                    TextButton(onClick = { preview(current) }) {
                        Text(stringResource(R.string.application_theme_reader_preview))
                    }
                }
                ComponentRow(
                    label = stringResource(R.string.application_theme_component_theme),
                    dayChecked = current.dayTheme,
                    nightChecked = current.nightTheme,
                    onDayChange = { update(current.copy(dayTheme = it)) },
                    onNightChange = { update(current.copy(nightTheme = it)) },
                )
                ComponentRow(
                    label = stringResource(R.string.application_theme_component_top_bar),
                    dayChecked = current.dayTopBar,
                    nightChecked = current.nightTopBar,
                    onDayChange = { update(current.copy(dayTopBar = it)) },
                    onNightChange = { update(current.copy(nightTopBar = it)) },
                )
                ComponentRow(
                    label = stringResource(R.string.application_theme_component_bottom_bar),
                    dayChecked = current.dayBottomBar,
                    nightChecked = current.nightBottomBar,
                    onDayChange = { update(current.copy(dayBottomBar = it)) },
                    onNightChange = { update(current.copy(nightBottomBar = it)) },
                )
                ComponentRow(
                    label = stringResource(R.string.application_theme_component_cover),
                    dayChecked = current.dayCover,
                    nightChecked = current.nightCover,
                    onDayChange = { update(current.copy(dayCover = it)) },
                    onNightChange = { update(current.copy(nightCover = it)) },
                )
                if (options.purpose != ThemeComponentPurpose.DELETE) {
                    ReaderComponentRow(
                        label = stringResource(R.string.application_theme_reader_bubble),
                        action = current.bubble,
                        available = options.bubbleAvailable,
                        allowReset = applying,
                        onChange = { update(current.copy(bubble = it)) },
                    )
                    ReaderComponentRow(
                        label = stringResource(R.string.application_theme_reader_card),
                        action = current.cardStyle,
                        available = options.cardStyleAvailable,
                        allowReset = applying,
                        onChange = { update(current.copy(cardStyle = it)) },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(current) }) {
                Text(stringResource(when (options.purpose) {
                    ThemeComponentPurpose.IMPORT -> R.string.application_theme_reader_import_library
                    ThemeComponentPurpose.APPLY -> R.string.application_theme_reader_apply_selected
                    ThemeComponentPurpose.DELETE -> R.string.ok
                }))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun ReaderComponentRow(
    label: String,
    action: ThemeReaderAction,
    available: Boolean,
    allowReset: Boolean,
    onChange: (ThemeReaderAction) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
        if (!available) Text(
            stringResource(R.string.application_theme_reader_missing),
            style = MaterialTheme.typography.bodySmall,
        )
        if (allowReset) {
            ThemeReaderAction.entries.forEach { choice ->
                val enabled = choice != ThemeReaderAction.SET || available
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.panelRowMinHeight).selectable(
                        selected = action == choice,
                        enabled = enabled,
                        role = Role.RadioButton,
                        onClick = { onChange(choice) },
                    ),
                ) {
                    RadioButton(selected = action == choice, onClick = null, enabled = enabled)
                    Text(stringResource(when (choice) {
                        ThemeReaderAction.KEEP -> R.string.application_theme_reader_keep
                        ThemeReaderAction.SET -> R.string.application_theme_reader_set
                        ThemeReaderAction.RESET -> R.string.application_theme_reader_reset
                    }), modifier = Modifier.padding(start = AppDimens.manageCardTitleSpacing))
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = action == ThemeReaderAction.SET, onCheckedChange = {
                    onChange(if (it) ThemeReaderAction.SET else ThemeReaderAction.KEEP)
                })
                Text(stringResource(R.string.application_theme_reader_import_library))
            }
        }
    }
}

@Composable
private fun ComponentRow(
    label: String,
    dayChecked: Boolean,
    nightChecked: Boolean,
    onDayChange: (Boolean) -> Unit,
    onNightChange: (Boolean) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = AppDimens.panelRowVerticalPadding),
        ) {
            Checkbox(checked = dayChecked, onCheckedChange = onDayChange)
            Text(stringResource(R.string.day), style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(end = AppDimens.panelRowVerticalPadding))
            Checkbox(checked = nightChecked, onCheckedChange = onNightChange)
            Text(stringResource(R.string.night), style = MaterialTheme.typography.bodySmall)
        }
    }
}
