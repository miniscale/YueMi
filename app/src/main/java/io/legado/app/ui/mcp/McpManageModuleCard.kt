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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionShape

/** 工具模块区块：模块名 + 工具数 + 开关，点击行展开具体工具清单，顶部展示已启用/总工具数 */
@Composable
internal fun McpManageModuleCard(
    state: McpManageUiState,
    onAction: (McpManageAction) -> Unit,
) {
    McpManageCard {
        FlowRow(
            modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(AppDimens.manageCardTitleSpacing),
        ) {
            McpManageCardTitle(stringResource(R.string.mcp_tool_modules))
            Text(
                text = stringResource(
                    R.string.mcp_enabled_tool_count,
                    state.enabledToolCount,
                    state.totalToolCount,
                ),
                modifier = Modifier.align(Alignment.CenterVertically),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(AppDimens.manageActionSpacing))
        state.modules.forEach { module ->
            key(module.id) {
                HorizontalDivider(thickness = AppDimens.dividerThickness)
                ModuleRow(module = module) {
                    onAction(McpManageAction.SetModuleEnabled(module.id, it))
                }
            }
        }
    }
}

@Composable
private fun ModuleRow(module: McpManageModule, onEnabledChange: (Boolean) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val title = stringResource(module.titleRes)
    val expandAction = stringResource(if (expanded) R.string.homepage_collapse else R.string.expand)
    Row(
        modifier = Modifier.fillMaxWidth().semantics { isTraversalGroup = true },
        horizontalArrangement = Arrangement.spacedBy(AppDimens.panelRowTrailingSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 标题和箭头共享一个展开目标，开关作为同级控件单独响应点击。
        Row(
            modifier = Modifier
                .weight(1f)
                .clickable(role = Role.Button, onClickLabel = expandAction) { expanded = !expanded }
                .heightIn(min = AppDimens.manageTouchTarget),
            horizontalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = null,
                modifier = Modifier.size(AppDimens.panelRowIconSize),
                colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
            )
            Text(
                text = title,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = module.toolCount.toString(),
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.surface, composeActionShape())
                    .padding(
                        horizontal = AppDimens.manageBadgePaddingHorizontal,
                        vertical = AppDimens.manageBadgePaddingVertical,
                    ),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Switch(
            checked = module.enabled,
            onCheckedChange = onEnabledChange,
            modifier = Modifier
                .heightIn(min = AppDimens.manageTouchTarget)
                .semantics { contentDescription = title },
        )
    }
    if (expanded) {
        // 工具名是客户端调用标识，保留原文和等宽排版。
        Text(
            text = remember(module.toolNames) { module.toolNames.joinToString("\n") },
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = AppDimens.manageActionSpacing)
                .background(MaterialTheme.colorScheme.surface, composeActionShape())
                .padding(AppDimens.manageCardPadding),
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
