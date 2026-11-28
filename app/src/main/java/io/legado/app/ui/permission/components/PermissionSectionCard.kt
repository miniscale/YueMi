package io.legado.app.ui.permission.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import com.script.rhino.ScriptPermission
import io.legado.app.ui.permission.PermissionSection
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composePanelShape
import io.legado.app.ui.theme.pageCardElevatedContainerColor
import io.legado.app.ui.theme.pageMutedIconTint
import io.legado.app.ui.theme.pageSecondaryTextColor

@Composable
internal fun PermissionSectionCard(
    modifier: Modifier = Modifier,
    section: PermissionSection,
    permissions: Map<ScriptPermission, Boolean>,
    onPermissionChange: (ScriptPermission, Boolean) -> Unit
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(
            horizontal = AppDimens.panelHorizontalPadding,
            vertical = AppDimens.panelTitleBottomPadding
        )
    ) {
        Text(
            text = stringResource(section.titleRes),
            style = MaterialTheme.typography.labelLarge,
            color = pageSecondaryTextColor(),
            modifier = Modifier.padding(vertical = AppDimens.manageCardTitleSpacing)
        )
        Card(
            colors = CardDefaults.cardColors(containerColor = pageCardElevatedContainerColor()),
            shape = composePanelShape()
        ) {
            section.items.forEachIndexed { index, permissionItem ->
                if (index > 0) HorizontalDivider()
                val checked = permissions[permissionItem.permission] ?: true
                val enabled = permissionItem.permission != ScriptPermission.LONG_TOAST ||
                    permissions[ScriptPermission.TOAST] != false
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .semantics(mergeDescendants = true) { }
                        .toggleable(
                            value = checked,
                            enabled = enabled,
                            role = Role.Switch,
                            onValueChange = { onPermissionChange(permissionItem.permission, it) }
                        )
                        .heightIn(min = AppDimens.panelRowMinHeight)
                        .padding(
                            horizontal = AppDimens.panelRowHorizontalPadding,
                            vertical = AppDimens.panelRowVerticalPadding
                        ),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Image(
                        imageVector = permissionItem.icon,
                        contentDescription = null,
                        colorFilter = ColorFilter.tint(pageMutedIconTint()),
                        modifier = Modifier.size(AppDimens.panelRowIconSize)
                    )
                    Spacer(Modifier.width(AppDimens.panelRowIconSpacing))
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(permissionItem.titleRes), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            stringResource(permissionItem.descRes),
                            style = MaterialTheme.typography.bodySmall,
                            color = pageSecondaryTextColor()
                        )
                    }
                    Spacer(Modifier.width(AppDimens.panelRowTrailingSpacing))
                    Switch(checked = checked, onCheckedChange = null, enabled = enabled)
                }
            }
        }
    }
}
