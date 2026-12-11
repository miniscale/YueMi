package io.legado.app.ui.mcp

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens

/** 工具模块区块：模块名 + 工具数 + 开关，点击行展开具体工具清单，顶部展示已启用/总工具数 */
@Composable
internal fun McpManageModuleCard(
    state: McpManageUiState,
    onAction: (McpManageAction) -> Unit,
) {
    // 展开状态是纯展示态：跨重组保留（rememberSaveable）即可，不必进 UiState 污染状态机
    var expandedIds by rememberSaveable { mutableStateOf(emptySet<String>()) }
    McpManageCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.mcp_tool_modules),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = stringResource(
                    R.string.mcp_enabled_tool_count,
                    state.enabledToolCount,
                    state.totalToolCount,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        state.modules.forEach { module ->
            HorizontalDivider(
                modifier = Modifier.padding(vertical = AppDimens.manageRowSpacing),
                thickness = AppDimens.dividerThickness,
            )
            val expanded = module.id in expandedIds
            // 整行点击切换展开；开关自身消费点击事件，不会误触展开
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        expandedIds = if (expanded) expandedIds - module.id else expandedIds + module.id
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(module.titleRes),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    text = "(${module.toolCount})",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(AppDimens.panelRowTrailingSpacing))
                Switch(
                    checked = module.enabled,
                    onCheckedChange = {
                        onAction(McpManageAction.SetModuleEnabled(module.id, it))
                    },
                )
            }
            if (expanded) {
                // 工具名是 MCP 客户端实际调用的标识，保持原文不本地化；等宽排版更易读
                Text(
                    text = module.toolNames.joinToString("\n"),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = AppDimens.manageRowSpacing),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

