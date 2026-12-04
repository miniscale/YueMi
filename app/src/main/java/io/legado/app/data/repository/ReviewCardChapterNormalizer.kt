package io.legado.app.data.repository

import io.legado.app.constant.AppPattern
import io.legado.app.utils.HtmlFormatter
import org.apache.commons.text.StringEscapeUtils
import java.net.URL

/**
 * 在 ContentProcessor 统计普通段落之前，对齐 BookContent 的单页正文预处理顺序。
 * 必须先整理 HTML 再解码实体，否则字面标签可能被当成真实标签处理，懒加载图片载体也可能丢失。
 * 这里只准备当前响应，不追踪正文下一页规则，也不写章节缓存。
 */
internal object ReviewCardChapterNormalizer {
    /**
     * 通过 [extract] 提取正文，参数语义与 AnalyzeRule.getString 的 unescape 一致，此处固定传 false。
     * 非文本内容直接返回；文本内容按 [redirectUrl] 补全图片地址，并遵循空行与特殊样式开关。
     */
    fun normalize(
        redirectUrl: URL?,
        isText: Boolean,
        keepBlankLine: Boolean,
        adaptSpecialStyle: Boolean,
        extract: (unescape: Boolean) -> String,
    ): String {
        var content = extract(false)
        if (!isText) return content
        val useHtmlMap = mutableMapOf<String, String>()
        // 特殊 HTML 片段先占位，避免格式化与实体解码破坏其原始标记；最后再原样还原。
        if (adaptSpecialStyle) {
            content = AppPattern.useHtmlRegex.replace(content) { match ->
                val placeholder = "{usehtml_${useHtmlMap.size}}"
                useHtmlMap[placeholder] = match.value
                placeholder
            }
        }
        content = HtmlFormatter.formatKeepImg(content, redirectUrl, keepBlankLine)
        if ('&' in content) content = StringEscapeUtils.unescapeHtml4(content)
        useHtmlMap.forEach { (placeholder, original) -> content = content.replace(placeholder, original) }
        return content
    }
}
