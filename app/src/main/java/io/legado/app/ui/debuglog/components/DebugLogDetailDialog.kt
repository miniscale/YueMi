package io.legado.app.ui.debuglog.components

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.legado.app.R
import io.legado.app.help.CacheManager
import io.legado.app.model.debug.DebugCategory
import io.legado.app.model.debug.DebugEvent
import io.legado.app.model.debug.DebugLevel
import io.legado.app.model.debug.DebugLogUtils
import io.legado.app.model.debug.ToastContext
import io.legado.app.model.debug.highlightText
import io.legado.app.ui.debuglog.DebugLogTextActivity
import io.legado.app.ui.theme.AppDimens
import io.legado.app.utils.toastOnUi
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun DebugLogDetailDialog(
    log: DebugEvent,
    onDismiss: () -> Unit,
    onCopy: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var opening by remember(log.id) { mutableStateOf(false) }
    var showSearch by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }

    Dialog(onDismissRequest = onDismiss) {
        Card(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .heightIn(max = 600.dp),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface
            )
        ) {
            Column(
                modifier = Modifier.fillMaxWidth()
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = when (log.level) {
                                    DebugLevel.ERROR -> Icons.Default.Error
                                    DebugLevel.WARN -> Icons.Default.Warning
                                    else -> Icons.Default.Info
                                },
                                tint = when (log.level) {
                                    DebugLevel.ERROR -> MaterialTheme.colorScheme.error
                                    DebugLevel.WARN -> MaterialTheme.colorScheme.tertiary
                                    else -> MaterialTheme.colorScheme.primary
                                },
                                contentDescription = null
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.debug_log_view_title),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Row {
                            IconButton(enabled = !opening, onClick = {
                                opening = true
                                scope.launch {
                                    try {
                                        val text = withContext(Dispatchers.Default) { log.fullDetailText() }
                                        openLogText(context, context.getString(R.string.debug_log_view_title), text)
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        context.toastOnUi(e.localizedMessage.orEmpty())
                                    } finally {
                                        opening = false
                                    }
                                }
                            }) {
                                Icon(Icons.Default.Code, contentDescription = stringResource(R.string.debug_log_open_editor))
                            }
                            IconButton(onClick = { showSearch = !showSearch }) {
                                Icon(Icons.Default.Search, contentDescription = "查找")
                            }
                            IconButton(onClick = onDismiss) {
                                Icon(Icons.Default.Close, contentDescription = "关闭")
                            }
                        }
                    }
                }

                if (showSearch) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            placeholder = { Text("在日志中查找...") },
                            leadingIcon = {
                                Icon(Icons.Default.Search, contentDescription = null)
                            },
                            trailingIcon = {
                                if (searchQuery.isNotEmpty()) {
                                    IconButton(onClick = { searchQuery = "" }) {
                                        Icon(Icons.Default.Close, contentDescription = "清除")
                                    }
                                }
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                imeAction = ImeAction.Search
                            ),
                            keyboardActions = KeyboardActions(
                                onSearch = {
                                    // searchQuery 状态变化会更新匹配文本的高亮，无需额外处理搜索按键。
                                }
                            )
                        )
                    }
                }

                // 内容区域：Column 的纵向滚动与可拖拽滚动条共用同一个 scrollState。
                Box(modifier = Modifier.weight(1f)) {
                    val scrollState = rememberScrollState()
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(scrollState)
                            .padding(16.dp)
                    ) {
                    DebugLogDetailSection(title = "基本信息", searchQuery = searchQuery) {
                        DetailRow("时间", DebugLogUtils.formatFullTime(log.time), searchQuery)
                        DetailRow("级别", log.level.displayName, searchQuery)
                        DetailRow("分类", log.category.displayName, searchQuery)

                        if (!log.dialogName.isNullOrBlank()) {
                            DetailRow("Dialog", log.dialogName, searchQuery)
                        }

                        if (!log.traceId.isNullOrBlank()) {
                            DetailRow("Trace ID", log.traceId, searchQuery)
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    DebugLogDetailSection(title = "消息", searchQuery = searchQuery) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Text(
                                text = highlightText(log.message, searchQuery),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(AppDimens.panelTopPadding).clickable {
                                    openLogText(context, context.getString(R.string.debug_log_view_title), log.message)
                                }.minimumInteractiveComponentSize()
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    when (log.category) {
                        DebugCategory.NETWORK -> {
                            key(log.id) {
                                NetworkResponseSection(log.id, searchQuery)
                            }
                            Spacer(Modifier.height(AppDimens.cardSpacing))
                            if (log.url != null) {
                                DebugLogDetailSection(title = "请求信息", searchQuery = searchQuery) {
                                    DetailRow("URL", log.url, searchQuery)
                                    DetailRow("方法", log.method ?: "-", searchQuery)
                                    DetailRow("状态码", log.statusCode?.toString() ?: "-", searchQuery)
                                    DetailRow("耗时", "${log.duration ?: 0}ms", searchQuery)
                                }

                                // 请求详情板块
                                if (log.userAgent != null || log.cookies != null || !log.requestHeaders.isNullOrEmpty()) {
                                    Spacer(Modifier.height(12.dp))
                                    DebugLogDetailSection(title = "请求详情", searchQuery = searchQuery) {
                                        log.userAgent?.let {
                                            DetailRow("User-Agent", it, searchQuery)
                                        }
                                        log.cookies?.let {
                                            DetailRow("Cookie", it, searchQuery)
                                        }

                                        // 显示其他请求头
                                        log.requestHeaders?.forEach { (key, value) ->
                                            if (key !in listOf("User-Agent", "Cookie", "X-Source-Name", "X-Source-Url")) {
                                                DetailRow(key, value, searchQuery)
                                            }
                                        }
                                    }
                                }

                                if (log.sourceName != null || log.sourceUrl != null) {
                                    Spacer(Modifier.height(12.dp))
                                    DebugLogDetailSection(title = "来源信息", searchQuery = searchQuery) {
                                        log.sourceName?.let { DetailRow("书源名", it, searchQuery) }
                                        log.sourceUrl?.let { DetailRow("书源URL", it, searchQuery) }
                                    }
                                }
                            }
                        }

                        DebugCategory.SOURCE, DebugCategory.RULE -> {
                            if (log.sourceName != null || log.sourceUrl != null || log.url != null) {
                                DebugLogDetailSection(title = "书源信息", searchQuery = searchQuery) {
                                    log.sourceName?.let { DetailRow("书源名", it, searchQuery) }
                                    log.sourceUrl?.let { DetailRow("书源URL", it, searchQuery) }
                                    log.url?.let { DetailRow("请求URL", it, searchQuery) }
                                    log.method?.let { DetailRow("请求方法", it, searchQuery) }
                                    log.statusCode?.let { DetailRow("状态码", it.toString(), searchQuery) }
                                    log.duration?.let { DetailRow("耗时", "${it}ms", searchQuery) }
                                }
                            }
                        }

                        DebugCategory.RSS -> {
                            if (log.sourceName != null || log.sourceUrl != null || log.url != null) {
                                DebugLogDetailSection(title = "订阅源信息", searchQuery = searchQuery) {
                                    log.sourceName?.let { DetailRow("订阅源名", it, searchQuery) }
                                    log.sourceUrl?.let { DetailRow("订阅源URL", it, searchQuery) }
                                    log.url?.let { DetailRow("请求URL", it, searchQuery) }
                                    log.method?.let { DetailRow("请求方法", it, searchQuery) }
                                    log.statusCode?.let { DetailRow("状态码", it.toString(), searchQuery) }
                                    log.duration?.let { DetailRow("耗时", "${it}ms", searchQuery) }
                                }
                            }
                        }

                        DebugCategory.TOAST -> {
                            val toastContext = ToastContext.fromTagsMap(log.tags)

                            if (toastContext.activityName != null) {
                                DebugLogDetailSection(title = "显示位置", searchQuery = searchQuery) {
                                    DetailRow("界面", toastContext.activityName, searchQuery)
                                }
                            }

                            if (toastContext.hasSourceContext()) {
                                Spacer(Modifier.height(12.dp))
                                DebugLogDetailSection(title = "源信息", searchQuery = searchQuery) {
                                    toastContext.sourceName?.let {
                                        DetailRow("源名称", it, searchQuery)
                                    }
                                    toastContext.sourceType?.let {
                                        DetailRow("源类型", it.displayName, searchQuery)
                                    }
                                    toastContext.ruleType?.let {
                                        DetailRow("规则类型", it.displayName, searchQuery)
                                    }
                                    toastContext.ruleLine?.let {
                                        DetailRow("规则行号", "第${it}行", searchQuery)
                                    }
                                }
                            }
                        }

                        else -> {
                            if (log.sourceName != null || log.sourceUrl != null) {
                                DebugLogDetailSection(title = "来源信息", searchQuery = searchQuery) {
                                    log.sourceName?.let { DetailRow("来源名", it, searchQuery) }
                                    log.sourceUrl?.let { DetailRow("来源URL", it, searchQuery) }
                                }
                            }
                        }
                    }

                    if (log.throwable != null) {
                        Spacer(Modifier.height(12.dp))
                        DebugLogDetailSection(title = "异常信息", searchQuery = searchQuery) {
                            val exceptionText = remember(log.throwable) { log.throwable.stackTraceToString() }
                            val clipboard = LocalClipboardManager.current
                            OutlinedButton(onClick = { clipboard.setText(AnnotatedString(exceptionText)) }) {
                                Text(stringResource(R.string.debug_log_copy_exception))
                            }
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { openLogText(context, context.getString(R.string.debug_log_exception_title), exceptionText) }
                                    .minimumInteractiveComponentSize(),
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.3f)
                            ) {
                                Text(
                                    text = highlightText(
                                        logTextPreview(exceptionText),
                                        searchQuery
                                    ),
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.padding(AppDimens.panelHorizontalPadding),
                                    maxLines = LOG_PREVIEW_LINES,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    if (!log.detail.isNullOrBlank()) {
                        Spacer(Modifier.height(12.dp))
                        DebugLogDetailSection(title = "详细内容", searchQuery = searchQuery) {
                            Text(
                                text = highlightText(log.detail ?: "", searchQuery),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.fillMaxWidth().clickable {
                                    openLogText(context, context.getString(R.string.debug_log_view_title), log.detail.orEmpty())
                                }.minimumInteractiveComponentSize()
                            )
                        }
                    }
                    }
                    io.legado.app.ui.widget.components.VerticalScrollbar(
                        state = scrollState,
                        modifier = Modifier.align(Alignment.CenterEnd)
                    )
                }

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    tonalElevation = 2.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.End
                    ) {
                        OutlinedButton(onClick = onDismiss) {
                            Text("关闭")
                        }

                        Spacer(Modifier.width(8.dp))

                        Button(onClick = onCopy) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("复制全部")
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun DebugLogDetailSection(
    title: String,
    searchQuery: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Text(
        text = highlightText(title, searchQuery),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(bottom = 8.dp)
    )

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceVariant,
        tonalElevation = 1.dp
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            content()
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DetailRow(
    label: String,
    value: String,
    searchQuery: String
) {
    val clipboardManager = LocalClipboardManager.current
    val context = LocalContext.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = { openLogText(context, label, value) },
                onLongClick = {
                    clipboardManager.setText(AnnotatedString(value))
                }
            )
            .minimumInteractiveComponentSize()
            .padding(vertical = AppDimens.panelTitleBottomPadding),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = highlightText(label, searchQuery),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(80.dp)
        )

        Text(
            text = highlightText(value, searchQuery),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier
                .weight(1f),
            overflow = TextOverflow.Ellipsis,
            maxLines = 3
        )
    }
}

/** 沿用只读文本预览通道，大文本通过缓存传递，避免 Binder 超限。 */
internal fun openLogText(context: Context, title: String, text: String) {
    val cacheKey = "debug_log_" + UUID.randomUUID()
    CacheManager.putMemory(cacheKey, text)
    try {
        context.startActivity(Intent(context, DebugLogTextActivity::class.java).apply {
            putExtra("cacheKey", cacheKey)
            putExtra("title", title)
            putExtra("languageName", "text.html.basic")
        })
    } catch (e: Exception) {
        CacheManager.deleteMemory(cacheKey)
        context.toastOnUi(e.localizedMessage.orEmpty())
    }
}
