package io.legado.app.ui.mcp

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens

/** 客户端配置区块：一键复制可直接粘进 MCP 客户端的 JSON 片段 */
@Composable
internal fun McpManageClientConfigCard(
    state: McpManageUiState,
    onAction: (McpManageAction) -> Unit,
) {
    McpManageCard {
        McpManageCardTitle(stringResource(R.string.mcp_client_config_title))
        state.addresses.firstOrNull()?.let { address ->
            Text(
                text = address,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(AppDimens.manageRowSpacing))
        Button(
            onClick = { onAction(McpManageAction.CopyClientConfig) },
            modifier = Modifier.fillMaxWidth(),
            enabled = state.canCopyConfig,
        ) {
            androidx.compose.foundation.Image(Icons.Default.ContentCopy, contentDescription = null)
            Spacer(Modifier.width(AppDimens.manageActionSpacing))
            Text(stringResource(R.string.mcp_copy_config))
        }
    }
}

