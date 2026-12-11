package io.legado.app.ui.mcp

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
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

/** 服务区块：开关、真实运行状态、全部访问地址（点地址复制，右侧按钮打开浏览器） */
@Composable
internal fun McpManageServiceCard(
    state: McpManageUiState,
    onAction: (McpManageAction) -> Unit,
) {
    McpManageCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                McpManageCardTitle(stringResource(R.string.mcp_service))
                Text(
                    text = stringResource(R.string.mcp_service_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = state.running || state.starting,
                onCheckedChange = { onAction(McpManageAction.SetServiceEnabled(it)) },
            )
        }
        Spacer(Modifier.height(AppDimens.manageRowSpacing))
        // 状态文案只跟服务真实状态走，不看偏好：偏好可能残留在进程被回收前
        Text(
            text = stringResource(
                when {
                    state.starting -> R.string.service_starting
                    state.running -> R.string.mcp_status_running
                    else -> R.string.mcp_status_stopped
                },
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = if (state.running) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        if (state.addresses.isNotEmpty()) {
            HorizontalDivider(
                modifier = Modifier.padding(vertical = AppDimens.manageRowSpacing),
                thickness = AppDimens.dividerThickness,
            )
            state.addresses.forEach { address ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onAction(McpManageAction.CopyAddress(address)) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = address,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    TextButton(onClick = { onAction(McpManageAction.OpenAddress(address)) }) {
                        Text(stringResource(R.string.open))
                    }
                }
            }
        }
    }
}

