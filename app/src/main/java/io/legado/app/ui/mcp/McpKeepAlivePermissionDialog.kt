package io.legado.app.ui.mcp

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.lib.theme.eInkGrayscale
import io.legado.app.ui.theme.AppDimens

/**
 * 开启开关后的权限清单提醒。
 *
 * 交互约定：一次列全 → 「一键授权」按清单顺序逐个申请 → 「以后再说」只关闭弹窗，
 * 不回滚开关（卡片里的清单会持续标红，随时可单独补授权）。
 */
@Composable
internal fun McpKeepAlivePermissionDialog(
    state: McpManageUiState,
    onAction: (McpManageAction) -> Unit,
) {
    if (!state.keepAlivePermissionDialogVisible) return
    BackHandler { onAction(McpManageAction.DismissPermissionDialog) }
    val hasMissing = state.keepAlivePermissions.any { !it.granted }
    AlertDialog(
        modifier = Modifier.eInkGrayscale(),
        onDismissRequest = { onAction(McpManageAction.DismissPermissionDialog) },
        title = { Text(stringResource(R.string.mcp_keepalive_dialog_title)) },
        text = {
            // 四项权限的用途说明在小屏上会超过弹窗高度，加一层滚动避免底部的按钮被挤出屏幕
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = stringResource(R.string.mcp_keepalive_dialog_message),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                state.keepAlivePermissions.forEach { item ->
                    Spacer(Modifier.height(AppDimens.manageRowSpacing))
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
                        text = stringResource(item.permission.descRes) + " · " + stringResource(
                            if (item.granted) {
                                R.string.mcp_permission_granted
                            } else {
                                R.string.mcp_permission_missing
                            },
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (item.granted) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (hasMissing) {
                        onAction(McpManageAction.GrantMissingPermissions)
                    } else {
                        onAction(McpManageAction.DismissPermissionDialog)
                    }
                },
            ) {
                Text(
                    stringResource(
                        if (hasMissing) R.string.mcp_keepalive_grant_all else R.string.ok,
                    ),
                )
            }
        },
        dismissButton = {
            if (hasMissing) {
                TextButton(onClick = { onAction(McpManageAction.DismissPermissionDialog) }) {
                    Text(stringResource(R.string.mcp_keepalive_later))
                }
            }
        },
    )
}

