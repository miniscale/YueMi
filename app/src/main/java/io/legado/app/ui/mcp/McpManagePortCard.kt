package io.legado.app.ui.mcp

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionShape

/** 端口区块：当前端口 + 数字输入 + 校验失败提示；提交动作交给 Activity 处理重启 */
@Composable
internal fun McpManagePortCard(
    state: McpManageUiState,
    onAction: (McpManageAction) -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val changed = state.portDraft != state.port.toString()
    val errorMessage = stringResource(R.string.mcp_port_invalid)
    var pendingConfirmation by remember { mutableStateOf(false) }
    // 等业务层确认草稿，校验失败时保留输入焦点和键盘，方便直接纠正。
    LaunchedEffect(pendingConfirmation, changed, state.portError) {
        if (pendingConfirmation && (state.portError || !changed)) {
            if (!state.portError) focusManager.clearFocus()
            pendingConfirmation = false
        }
    }
    val confirm = {
        if (changed) {
            pendingConfirmation = true
            onAction(McpManageAction.ConfirmPort)
        } else {
            focusManager.clearFocus()
        }
    }
    McpManageCard {
        McpManageCardTitle(stringResource(R.string.mcp_port_summary, state.port))
        Spacer(Modifier.height(AppDimens.manageRowSpacing))
        Row(
            horizontalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = state.portDraft,
                onValueChange = { onAction(McpManageAction.EditPort(it)) },
                modifier = Modifier.weight(1f).semantics {
                    if (state.portError) error(errorMessage)
                },
                label = { Text(stringResource(R.string.mcp_port_title)) },
                shape = composeActionShape(),
                singleLine = true,
                isError = state.portError,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { confirm() }),
            )
            Button(
                onClick = confirm,
                enabled = changed,
                modifier = Modifier.sizeIn(
                    minWidth = AppDimens.manageTouchTarget,
                    minHeight = AppDimens.manageTouchTarget,
                ),
                shape = composeActionShape(),
                contentPadding = PaddingValues(horizontal = AppDimens.manageCardPadding),
            ) {
                Text(stringResource(R.string.ok))
            }
        }
        // 错误提示使用整行宽度，避免长文案挤在输入框下方并改变按钮对齐位置。
        if (state.portError) {
            Spacer(Modifier.height(AppDimens.manageCardTitleSpacing))
            Text(
                text = errorMessage,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}
