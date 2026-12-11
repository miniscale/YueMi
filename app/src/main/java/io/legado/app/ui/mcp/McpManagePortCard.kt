package io.legado.app.ui.mcp

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens

/** 端口区块：当前端口 + 数字输入 + 校验失败提示；提交动作交给 Activity 处理重启 */
@Composable
internal fun McpManagePortCard(
    state: McpManageUiState,
    onAction: (McpManageAction) -> Unit,
) {
    // 显式声明可空 composable 类型，避免 if 分支里的 lambda 推断成非空类型
    val errorText: (@Composable () -> Unit)? = if (state.portError) {
        { Text(stringResource(R.string.mcp_port_invalid)) }
    } else {
        null
    }
    McpManageCard {
        McpManageCardTitle(stringResource(R.string.mcp_port_title))
        Text(
            text = stringResource(R.string.mcp_port_summary, state.port),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(AppDimens.manageRowSpacing))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = state.portDraft,
                onValueChange = { onAction(McpManageAction.EditPort(it)) },
                modifier = Modifier.weight(1f),
                singleLine = true,
                isError = state.portError,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                supportingText = errorText,
            )
            TextButton(onClick = { onAction(McpManageAction.ConfirmPort) }) {
                Text(stringResource(R.string.ok))
            }
        }
    }
}

