package io.legado.app.ui.mcp

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionShape

/** 客户端配置区块：一键复制可直接粘进 MCP 客户端的 JSON 片段 */
@Composable
internal fun McpClientConfigAction(
    state: McpManageUiState,
    onAction: (McpManageAction) -> Unit,
) {
    Button(
        onClick = { onAction(McpManageAction.CopyClientConfig) },
        modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.manageTouchTarget),
        enabled = state.canCopyConfig,
        shape = composeActionShape(),
    ) {
        Image(
            imageVector = Icons.Default.ContentCopy,
            contentDescription = null,
            modifier = Modifier.size(ButtonDefaults.IconSize),
            colorFilter = ColorFilter.tint(LocalContentColor.current),
        )
        Spacer(Modifier.width(AppDimens.manageActionSpacing))
        Text(stringResource(R.string.mcp_copy_config))
    }
    Spacer(Modifier.height(AppDimens.manageRowSpacing))
    Text(
        text = stringResource(
            if (state.canCopyConfig) R.string.mcp_config_notice else R.string.mcp_config_unavailable,
        ),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
