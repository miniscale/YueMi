package io.legado.app.ui.mcp

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens

/**
 * 后台保活悬浮球区块：开关 + 权限清单。
 *
 * 权限状态每行直显"已授予/去授予"，缺必需项时整块转为错误色提示——用户不必点开系统设置
 * 才发现少哪一项。开启开关的提醒弹窗由 [McpKeepAlivePermissionDialog] 承担。
 */
@Composable
internal fun McpManageKeepAliveCard(
    state: McpManageUiState,
    onAction: (McpManageAction) -> Unit,
) {
    McpManageCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                McpManageCardTitle(stringResource(R.string.mcp_keepalive_ball_title))
                Text(
                    text = stringResource(R.string.mcp_keepalive_ball_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = state.keepAliveBall,
                onCheckedChange = { onAction(McpManageAction.SetKeepAliveBall(it)) },
            )
        }
        if (!state.keepAliveBall) return@McpManageCard
        HorizontalDivider(
            modifier = Modifier.padding(vertical = AppDimens.manageRowSpacing),
            thickness = AppDimens.dividerThickness,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.mcp_keepalive_permission_title),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = stringResource(
                    R.string.mcp_keepalive_permission_count,
                    state.grantedPermissionCount,
                    state.keepAlivePermissions.size,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = if (state.missingRequiredPermissionCount > 0) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            TextButton(onClick = { onAction(McpManageAction.ShowPermissionDialog) }) {
                Text(stringResource(R.string.mcp_keepalive_permission_check))
            }
        }
        state.keepAlivePermissions.forEach { item ->
            PermissionRow(item = item, onGrant = {
                onAction(McpManageAction.GrantPermission(item.permission))
            })
        }
        if (state.missingRequiredPermissionCount > 0) {
            Spacer(Modifier.height(AppDimens.manageRowSpacing))
            Text(
                text = stringResource(R.string.mcp_keepalive_missing_warning),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

/** 单项权限行：名称（含必需/建议）+ 用途 + 状态或「去授予」 */
@Composable
private fun PermissionRow(
    item: McpManagePermission,
    onGrant: () -> Unit,
) {
    HorizontalDivider(
        modifier = Modifier.padding(vertical = AppDimens.manageRowSpacing),
        thickness = AppDimens.dividerThickness,
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(
                    R.string.mcp_permission_title_format,
                    stringResource(item.permission.titleRes),
                    stringResource(
                        if (item.required) {
                            R.string.mcp_permission_required
                        } else {
                            R.string.mcp_permission_optional
                        },
                    ),
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = stringResource(item.permission.descRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (item.granted) {
            Text(
                text = stringResource(R.string.mcp_permission_granted),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        } else {
            TextButton(onClick = onGrant) {
                Text(stringResource(R.string.mcp_permission_grant))
            }
        }
    }
}

