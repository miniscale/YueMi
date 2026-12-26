package io.legado.app.help.book

import java.util.regex.Pattern

// 仅多段还原需要正则，普通正文和单段正文不触发编译。
private object UseHtmlMarkers {
    val web = Pattern.compile("""\{usehtml_[0-9]+\}""")
    val layout = Pattern.compile("""特殊格式的占位不应该被看见[0-9]+。""")
}

/**
 * 按原映射顺序的字面替换语义还原特殊 HTML。两种占位符各自不会重叠，正常片段又以
 * 标签或换行隔开，不会与相邻正文拼出新占位符，因此可以一次扫描还原所有命中。
 * 若片段内嵌占位符、边界不安全或键格式不符，后一次替换可能依赖前一次的结果。
 */
internal fun String.restoreUseHtml(blocks: Map<String, String>): String {
    if (blocks.isEmpty()) return this
    if (blocks.size == 1) {
        val (key, html) = blocks.entries.first()
        return replace(key, html)
    }

    val marker = if (blocks.keys.first().startsWith('{')) UseHtmlMarkers.web else UseHtmlMarkers.layout
    val matcher = marker.matcher("")
    for ((key, html) in blocks) {
        val isolated = (html.startsWith('<') && html.endsWith('>')) ||
            (html.startsWith('\n') && html.endsWith('\n'))
        if (!isolated || !matcher.reset(key).matches() || matcher.reset(html).find()) {
            return blocks.entries.fold(this) { text, (placeholder, original) ->
                text.replace(placeholder, original)
            }
        }
    }
    matcher.reset(this)
    var result: StringBuilder? = null
    var start = 0
    while (matcher.find()) {
        val html = blocks[matcher.group()] ?: continue
        if (result == null) result = StringBuilder(length)
        result.append(this, start, matcher.start()).append(html)
        start = matcher.end()
    }
    return result?.append(this, start, length)?.toString() ?: this
}
