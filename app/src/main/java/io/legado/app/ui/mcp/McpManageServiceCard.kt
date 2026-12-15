package io.legado.app.ui.mcp

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionShape

/** 服务区块：开关、真实运行状态、全部访问地址（点地址复制，右侧按钮打开浏览器） */
@Composable
internal fun McpManageServiceCard(
    state: McpManageUiState,
    onAction: (McpManageAction) -> Unit,
) {
    McpManageCard {
        val enabled = state.running || state.starting
        val colors = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(composeActionShape())
                .toggleable(enabled, role = Role.Switch) {
                    onAction(McpManageAction.SetServiceEnabled(it))
                }
                .heightIn(min = AppDimens.manageTouchTarget),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing),
        ) {
            FlowRow(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing),
                verticalArrangement = Arrangement.spacedBy(AppDimens.manageCardTitleSpacing),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                McpManageCardTitle(stringResource(R.string.mcp_service))
                Text(
                    text = stringResource(
                        when {
                            state.starting -> R.string.service_starting
                            state.running -> R.string.mcp_status_running
                            else -> R.string.mcp_status_stopped
                        },
                    ),
                    modifier = Modifier
                        .background(if (enabled) colors.primary else colors.surface, composeActionShape())
                        .padding(
                            horizontal = AppDimens.manageBadgePaddingHorizontal,
                            vertical = AppDimens.manageBadgePaddingVertical,
                        ),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (enabled) colors.onPrimary else colors.onSurface,
                )
            }
            Switch(checked = enabled, onCheckedChange = null)
        }
        Text(
            text = stringResource(R.string.mcp_service_desc),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
        state.addresses.forEach { address ->
            Spacer(Modifier.height(AppDimens.manageActionSpacing))
            McpAddressRow(address, onAction)
        }
        Spacer(Modifier.height(AppDimens.manageCardPadding))
        McpClientConfigAction(state, onAction)
    }
}

@Composable
private fun McpAddressRow(address: String, onAction: (McpManageAction) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { isTraversalGroup = true }
            .clip(composeActionShape())
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.copy_url)) {
                    onAction(McpManageAction.CopyAddress(address))
                }
                .heightIn(min = AppDimens.manageTouchTarget)
                .padding(horizontal = AppDimens.manageActionSpacing, vertical = AppDimens.manageRowSpacing),
            horizontalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = address,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Image(
                imageVector = Icons.Default.ContentCopy,
                contentDescription = null,
                modifier = Modifier.size(AppDimens.panelRowIconSize),
                colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
            )
        }
        TextButton(
            onClick = { onAction(McpManageAction.OpenAddress(address)) },
            shape = composeActionShape(),
        ) {
            Text(stringResource(R.string.open))
        }
    }
}
