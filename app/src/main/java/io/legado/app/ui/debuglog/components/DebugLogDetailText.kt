package io.legado.app.ui.debuglog.components

import io.legado.app.help.http.DebugResponseStore
import io.legado.app.model.debug.DebugCategory
import io.legado.app.model.debug.DebugEvent
import io.legado.app.model.debug.DebugLogUtils

internal const val LOG_PREVIEW_LINES = 12
private const val LOG_PREVIEW_CHARS = 4000

/** 仅限制界面预览，复制和编辑器始终使用原文。 */
internal fun logTextPreview(text: String): String {
    if (text.length <= LOG_PREVIEW_CHARS) return text
    // UTF-16 边界若落在代理对之间，少显示一个字符以保留完整码点。
    val end = if (text[LOG_PREVIEW_CHARS - 1].isHighSurrogate() && text[LOG_PREVIEW_CHARS].isLowSurrogate()) {
        LOG_PREVIEW_CHARS - 1
    } else {
        LOG_PREVIEW_CHARS
    }
    return text.take(end) + "…"
}

/** 整条日志保留所有字段，响应使用打开时的有界缓存快照。 */
internal fun DebugEvent.fullDetailText(): String = buildString {
    appendLine("[${level.displayName}] ${category.displayName}")
    appendLine(DebugLogUtils.formatFullTime(time))
    appendLine(message)
    listOf(
        "Dialog" to dialogName, "Trace ID" to traceId, "Request ID" to requestId,
        "URL" to url, "Method" to method, "Status" to statusCode,
        "Duration (ms)" to duration, "Source" to sourceName, "Source URL" to sourceUrl,
        "User-Agent" to userAgent, "Cookie" to cookies
    ).forEach { (label, value) -> if (value != null) appendLine("$label: $value") }
    requestHeaders?.forEach { (label, value) -> appendLine("$label: $value") }
    tags.forEach { (label, value) -> appendLine("$label: $value") }
    detail?.let { appendLine(it) }
    throwable?.let { appendLine(it.stackTraceToString()) }
    if (category == DebugCategory.NETWORK) {
        DebugResponseStore.snapshot(id)?.let {
            appendLine("Response (complete=${it.complete}, truncated=${it.truncated}):")
            appendLine(it.text)
        }
    }
}
