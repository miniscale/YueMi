package io.legado.app.ui.mcp

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.legado.app.R

/** 静态说明：用途边界与"关闭后不监听端口"的承诺 */
@Composable
internal fun McpManageNoteCard() {
    McpManageCard {
        Text(
            text = stringResource(R.string.mcp_local_network_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

