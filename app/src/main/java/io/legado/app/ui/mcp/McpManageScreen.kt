package io.legado.app.ui.mcp

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.widget.components.AppPageTopBar
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.navigationBarBottomInset

/**
 * MCP 服务管理页（入口：我的 - 精准管理 - MCP 服务管理）。
 *
 * 将连接信息与配置复制放在首卡，避免工具列表展开后难以找到连接入口。
 * 只读 [McpManageUiState]、只抛 [McpManageAction]，平台操作由 `McpManageActivity` 执行。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun McpManageScreen(
    state: McpManageUiState,
    onAction: (McpManageAction) -> Unit,
) {
    AppScaffold(
        topBar = {
            AppPageTopBar(
                title = stringResource(R.string.mcp_manage),
                subtitle = stringResource(R.string.mcp_manage_desc),
                onBackClick = { onAction(McpManageAction.Back) },
                actions = {
                    IconButton(onClick = { onAction(McpManageAction.ShowHelp) }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.HelpOutline,
                            contentDescription = stringResource(R.string.help),
                        )
                    }
                },
            )
        },
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier.padding(paddingValues),
            contentPadding = PaddingValues(
                top = AppDimens.cardSpacing,
                bottom = AppDimens.screenPadding + navigationBarBottomInset,
                start = AppDimens.screenPadding,
                end = AppDimens.screenPadding,
            ),
            verticalArrangement = Arrangement.spacedBy(AppDimens.cardSpacing),
        ) {
            item(key = "service") { McpManageServiceCard(state, onAction) }
            item(key = "keepAlive") { McpManageKeepAliveCard(state, onAction) }
            item(key = "port") { McpManagePortCard(state, onAction) }
            item(key = "modules") { McpManageModuleCard(state, onAction) }
            item(key = "note") { McpManageNoteCard() }
        }
    }
    McpKeepAlivePermissionDialog(state, onAction)
}

@Preview(showBackground = true)
@Preview(name = "窄屏大字", widthDp = 320, fontScale = 1.5f, locale = "zh", showBackground = true)
@Composable
private fun McpManageScreenPreview() {
    io.legado.app.ui.theme.LegadoTheme {
        McpManageScreen(
            state = McpManageUiState(
                running = true,
                addresses = listOf("http://192.168.1.10:1124/mcp"),
                modules = listOf(
                    McpManageModule(
                        "bookshelf",
                        R.string.mcp_module_bookshelf,
                        51,
                        listOf("bookshelf_tag_list", "bookshelf_stats_get"),
                        true,
                    ),
                    McpManageModule(
                        "developer",
                        R.string.mcp_module_developer,
                        6,
                        listOf("debug_log_list", "debug_log_get", "debug_log_clear"),
                        false,
                    ),
                ),
                enabledToolCount = 51,
                totalToolCount = 57,
                keepAliveBall = true,
                keepAlivePermissions = listOf(
                    McpManagePermission(McpKeepAlivePermission.OVERLAY, true, true),
                    McpManagePermission(McpKeepAlivePermission.NOTIFICATION, true, true),
                    McpManagePermission(McpKeepAlivePermission.BATTERY, false, false),
                ),
            ),
            onAction = {},
        )
    }
}
