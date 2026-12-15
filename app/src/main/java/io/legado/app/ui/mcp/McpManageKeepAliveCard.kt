package io.legado.app.ui.mcp

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionShape

/** 后台保活悬浮球和逐项权限状态。开启后的提醒由 [McpKeepAlivePermissionDialog] 承担。 */
@Composable
internal fun McpManageKeepAliveCard(
    state: McpManageUiState,
    onAction: (McpManageAction) -> Unit,
) {
    McpManageCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(
                    value = state.keepAliveBall,
                    role = Role.Switch,
                    onValueChange = { onAction(McpManageAction.SetKeepAliveBall(it)) },
                )
                .heightIn(min = AppDimens.manageTouchTarget),
            horizontalArrangement = Arrangement.spacedBy(AppDimens.panelRowTrailingSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(AppDimens.manageCardTitleSpacing),
            ) {
                McpManageCardTitle(stringResource(R.string.mcp_keepalive_ball_title))
                Text(
                    text = stringResource(R.string.mcp_keepalive_ball_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = state.keepAliveBall, onCheckedChange = null)
        }
        if (!state.keepAliveBall) return@McpManageCard
        val missingRequired = state.missingRequiredPermissionCount > 0
        HorizontalDivider(
            modifier = Modifier.padding(vertical = AppDimens.manageActionSpacing),
            thickness = AppDimens.dividerThickness,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth().semantics { isTraversalGroup = true },
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(AppDimens.manageCardTitleSpacing),
        ) {
            Column(
                modifier = Modifier
                    .align(Alignment.CenterVertically)
                    .padding(end = AppDimens.manageActionSpacing)
                    .semantics(mergeDescendants = true) {},
            ) {
                Text(
                    text = stringResource(R.string.mcp_keepalive_permission_title),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = stringResource(
                        R.string.mcp_keepalive_permission_count,
                        state.grantedPermissionCount,
                        state.keepAlivePermissions.size,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (missingRequired) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            OutlinedButton(
                onClick = { onAction(McpManageAction.ShowPermissionDialog) },
                modifier = Modifier.heightIn(min = AppDimens.manageTouchTarget),
                shape = composeActionShape(),
            ) {
                Text(stringResource(R.string.mcp_keepalive_permission_check))
            }
        }
        if (missingRequired) {
            Spacer(Modifier.height(AppDimens.manageRowSpacing))
            Text(
                text = stringResource(R.string.mcp_keepalive_missing_warning),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        state.keepAlivePermissions.forEach { permissionItem ->
            PermissionRow(permissionItem = permissionItem) {
                onAction(McpManageAction.GrantPermission(permissionItem.permission))
            }
        }
    }
}

/** 单项权限行：名称（含必需/建议）+ 用途 + 状态或「去授予」 */
@Composable
private fun PermissionRow(
    permissionItem: McpManagePermission,
    onGrant: () -> Unit,
) {
    val permissionTitle = stringResource(permissionItem.permission.titleRes)
    val requirement = stringResource(
        if (permissionItem.required) R.string.mcp_permission_required else R.string.mcp_permission_optional,
    )
    HorizontalDivider(
        modifier = Modifier.padding(vertical = AppDimens.manageActionSpacing),
        thickness = AppDimens.dividerThickness,
    )
    Column(
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(AppDimens.manageCardTitleSpacing),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(AppDimens.manageCardTitleSpacing),
        ) {
            Text(
                text = stringResource(R.string.mcp_permission_title_format, permissionTitle, requirement),
                modifier = Modifier
                    .align(Alignment.CenterVertically)
                    .padding(end = AppDimens.manageActionSpacing),
                style = MaterialTheme.typography.titleSmall,
            )
            if (permissionItem.granted) {
                Text(
                    text = stringResource(R.string.mcp_permission_granted),
                    modifier = Modifier.align(Alignment.CenterVertically),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            } else {
                val grantText = stringResource(R.string.mcp_permission_grant)
                val grantDescription = stringResource(
                    R.string.mcp_permission_title_format,
                    permissionTitle,
                    grantText,
                )
                TextButton(
                    onClick = onGrant,
                    modifier = Modifier
                        .heightIn(min = AppDimens.manageTouchTarget)
                        .semantics { contentDescription = grantDescription },
                    shape = composeActionShape(),
                ) {
                    Text(grantText)
                }
            }
        }
        Text(
            text = stringResource(permissionItem.permission.descRes),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
