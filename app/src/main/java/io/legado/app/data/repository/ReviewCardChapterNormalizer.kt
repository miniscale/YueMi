package io.legado.app.data.repository

import io.legado.app.constant.AppPattern
import io.legado.app.utils.HtmlFormatter
import org.apache.commons.text.StringEscapeUtils
import java.net.URL

/**
 * Mirrors BookContent's single-page preparation before ContentProcessor counts ordinary paragraphs.
 * Unescaping before HTML formatting would turn literal markup into tags and lose lazy image carriers.
 * This deliberately neither follows next-page rules nor writes chapter caches.
 */
internal object ReviewCardChapterNormalizer {
    /** [extract] receives the same unescape flag as AnalyzeRule.getString. */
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
