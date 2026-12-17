package io.legado.app.ui.book.read.paragraphReview.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import io.legado.app.R
import io.legado.app.domain.model.ParagraphReviewItem
import io.legado.app.ui.book.read.paragraphReview.ReviewBlockRules
import io.legado.app.ui.book.read.paragraphReview.reviewBlockKeywords
import io.legado.app.ui.book.read.paragraphReview.reviewBlockUserId
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionShape
import io.legado.app.ui.widget.components.dialog.AppAdaptiveDialog

/** 快捷屏蔽复核用户身份，批量管理在保存前仅编辑本次草稿。 */
@Composable
internal fun ReviewBlockDialog(
    rules: ReviewBlockRules,
    candidate: ParagraphReviewItem?,
    saving: Boolean,
    onSave: (ReviewBlockRules) -> Unit,
    onDismiss: () -> Unit,
) {
    val id = candidate?.userId?.let(::reviewBlockUserId)
    var draft by remember(rules, id) { mutableStateOf(rules) }
    var input by rememberSaveable { mutableStateOf("") }
    val duplicate = input.isNotBlank() && draft.keywords.any { it.equals(input.trim(), ignoreCase = true) }
    fun includingInput() = if (input.isBlank()) draft else draft.copy(keywords = reviewBlockKeywords(draft.keywords + input))
    val quick = candidate != null && id != null
    AppAdaptiveDialog(
        title = stringResource(if (quick) R.string.review_block_user else R.string.review_block_manage),
        contentButtonSpacing = AppDimens.paragraphReviewDialogContentButtonSpacing,
        bottomPadding = AppDimens.paragraphReviewDialogBottomPadding,
        onDismiss = { if (!saving) onDismiss() },
        buttons = {
            TextButton(enabled = !saving, onClick = onDismiss, shape = composeActionShape()) {
                Text(stringResource(R.string.cancel))
            }
            TextButton(
                enabled = !saving && (quick || !duplicate && (input.isNotBlank() || draft != rules)),
                shape = composeActionShape(),
                onClick = {
                    if (candidate != null && id != null) {
                        onSave(rules.copy(users = rules.users + (id to candidate.userName)))
                    } else onSave(includingInput())
                },
            ) { Text(stringResource(if (saving) R.string.loading else if (quick) R.string.confirm else R.string.action_save)) }
        },
    ) {
        LazyColumn {
            if (candidate != null && id != null) {
                item {
                    Text(stringResource(R.string.review_block_confirm, candidate.userName.ifBlank { id }, id))
                }
            } else {
                item {
                    Text(stringResource(R.string.review_block_keywords), style = MaterialTheme.typography.bodyMedium)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = input, onValueChange = { if (it.length <= 128) input = it },
                            modifier = Modifier.weight(1f), singleLine = true, enabled = !saving,
                            label = { Text(stringResource(R.string.review_block_input)) }, isError = duplicate,
                        )
                        IconButton(enabled = !saving && input.isNotBlank() && !duplicate, onClick = {
                            draft = includingInput()
                            input = ""
                        }) { Icon(Icons.Default.Add, stringResource(R.string.add)) }
                    }
                    if (duplicate) Text(stringResource(R.string.review_block_duplicate), color = MaterialTheme.colorScheme.error)
                }
                items(draft.keywords.sorted(), key = { "keyword:$it" }) { keyword ->
                    BlockRow(keyword, !saving) { draft = draft.copy(keywords = draft.keywords - keyword) }
                }
                item {
                    Column(Modifier.padding(top = AppDimens.manageRowSpacing)) {
                        Text(stringResource(R.string.review_block_users), style = MaterialTheme.typography.titleSmall)
                        if (draft.users.isEmpty()) Text(stringResource(R.string.review_block_hint),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                items(draft.users.keys.toList(), key = { "user:$it" }) { user ->
                    val name = draft.users.getValue(user)
                    BlockRow(if (name.isBlank()) user else "$name · $user", !saving) {
                        draft = draft.copy(users = draft.users - user)
                    }
                }
            }
        }
    }
}

@Composable
private fun BlockRow(label: String, enabled: Boolean, onRemove: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = AppDimens.paragraphReviewTouchTarget), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        IconButton(enabled = enabled, onClick = onRemove) {
            Icon(Icons.Default.Close, stringResource(R.string.review_block_remove, label))
        }
    }
}
