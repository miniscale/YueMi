package io.legado.app.ui.debuglog.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import io.legado.app.R
import io.legado.app.help.http.DebugResponseStore
import io.legado.app.model.debug.highlightText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun NetworkResponseSection(eventId: String, searchQuery: String) {
    val scope = rememberCoroutineScope()
    val clipboardManager = LocalClipboardManager.current
    val context = LocalContext.current
    val responseTitle = stringResource(R.string.debug_log_response)
    val incompleteMessage = stringResource(R.string.debug_log_response_incomplete)
    var snapshot by remember(eventId) { mutableStateOf<DebugResponseStore.Snapshot?>(null) }
    var copying by remember(eventId) { mutableStateOf(false) }
    var resultMessage by remember(eventId) { mutableStateOf<Int?>(R.string.debug_log_response_loading) }
    LaunchedEffect(eventId) {
        try {
            snapshot = withContext(Dispatchers.Default) { DebugResponseStore.snapshot(eventId) }
            resultMessage = null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            resultMessage = R.string.debug_log_response_load_failed
        }
    }

    DebugLogDetailSection(title = responseTitle, searchQuery = searchQuery) {
        Text(
            text = stringResource(R.string.debug_log_response_hint),
            style = MaterialTheme.typography.bodySmall
        )
        snapshot?.let { response ->
            if (response.text.isNotEmpty()) {
                Text(
                    text = highlightText(logTextPreview(response.text), searchQuery),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    maxLines = LOG_PREVIEW_LINES,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().clickable {
                        val text = if (response.truncated || !response.complete) {
                            incompleteMessage + "\n\n" + response.text
                        } else {
                            response.text
                        }
                        openLogText(context, responseTitle, text)
                    }.minimumInteractiveComponentSize()
                )
                if (response.truncated || !response.complete) {
                    Text(stringResource(R.string.debug_log_response_incomplete), style = MaterialTheme.typography.bodySmall)
                }
            } else {
                Text(stringResource(if (response.complete) R.string.debug_log_response_empty else R.string.debug_log_response_unread))
            }
        }
        if (snapshot == null && resultMessage != R.string.debug_log_response_loading && resultMessage != R.string.debug_log_response_load_failed) {
            Text(stringResource(R.string.debug_log_response_unavailable))
        }
        OutlinedButton(
            enabled = !copying,
            onClick = {
                if (!copying) {
                    copying = true
                    resultMessage = null
                    scope.launch {
                        try {
                            // 复制时重新取快照，以包含预览后业务继续读取的内容。
                            val latest = withContext(Dispatchers.Default) { DebugResponseStore.snapshot(eventId) }
                            snapshot = latest
                            val result: Pair<AnnotatedString?, Int> = run {
                                val snapshot = latest
                                when {
                                    snapshot == null -> null to R.string.debug_log_response_unavailable
                                    snapshot.text.isEmpty() -> null to if (snapshot.complete) {
                                        R.string.debug_log_response_empty
                                    } else {
                                        R.string.debug_log_response_unread
                                    }
                                    else -> AnnotatedString(snapshot.text) to when {
                                        snapshot.truncated && !snapshot.complete ->
                                            R.string.debug_log_response_partial_truncated_copied
                                        snapshot.truncated -> R.string.debug_log_response_truncated_copied
                                        !snapshot.complete -> R.string.debug_log_response_partial_copied
                                        else -> R.string.debug_log_response_copied
                                    }
                                }
                            }
                            result.first?.let { clipboardManager.setText(it) }
                            resultMessage = result.second
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            resultMessage = R.string.debug_log_response_copy_failed
                        } finally {
                            copying = false
                        }
                    }
                }
            }
        ) {
            Text(
                stringResource(
                    if (copying) R.string.debug_log_copying_response else R.string.debug_log_copy_response
                )
            )
        }
        resultMessage?.let { message ->
            Text(text = stringResource(message), style = MaterialTheme.typography.bodySmall)
        }
    }
}
