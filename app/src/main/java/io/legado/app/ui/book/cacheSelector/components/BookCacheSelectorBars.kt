package io.legado.app.ui.book.cacheSelector.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Help
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionShape
import io.legado.app.ui.theme.pageAccentColor
import io.legado.app.ui.widget.components.AppPageTopBar

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun BookCacheSelectorTopBar(
    onBackClick: () -> Unit,
    onSearchClick: () -> Unit,
    onHelpClick: () -> Unit
) {
    AppPageTopBar(
        title = stringResource(R.string.bcs_title),
        onBackClick = onBackClick,
        actions = {
            IconButton(onClick = onSearchClick) {
                Icon(Icons.Default.Search, stringResource(R.string.action_search))
            }
            IconButton(onClick = onHelpClick) {
                Icon(Icons.Default.Help, stringResource(R.string.help))
            }
        }
    )
}

@Composable
internal fun BookCacheSelectorBottomBar(
    canSave: Boolean,
    canExport: Boolean,
    onSaveClick: () -> Unit,
    onExportClick: () -> Unit
) {
    val accentColor = pageAccentColor()
    // 操作栏独占导航栏内边距，透出页面背景，避免底部重复留白或出现异色色块。
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = AppDimens.screenPadding, vertical = AppDimens.manageCardPadding),
        horizontalArrangement = Arrangement.spacedBy(AppDimens.manageCardPadding)
    ) {
        Button(
            onClick = onSaveClick,
            modifier = Modifier.weight(1f),
            shape = composeActionShape(),
            enabled = canSave,
            colors = ButtonDefaults.buttonColors(
                containerColor = accentColor,
                contentColor = MaterialTheme.colorScheme.onPrimary
            )
        ) {
            Text(stringResource(R.string.bcs_save_selection))
        }
        OutlinedButton(
            onClick = onExportClick,
            modifier = Modifier.weight(1f),
            shape = composeActionShape(),
            enabled = canExport,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = accentColor)
        ) {
            Text(stringResource(R.string.bcs_export_selected))
        }
    }
}
