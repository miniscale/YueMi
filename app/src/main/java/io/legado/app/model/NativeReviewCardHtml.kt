package io.legado.app.model

import io.legado.app.constant.AppPattern

/**
 * 在 Android HTML 解析前保护块级评论图片的非标准嵌套引号 URL，并强制独立成行。
 *
 * 整段 HTML 仍只解析一次，图片前后的 b/font/link 标签作用域保持不变。内部标记仅用于
 * ImageSpan 回查原 src，不进入图片缓存或点击脚本。损坏数据也要保护：旧 SVG 回退原图，
 * native 载体由阅读页显示错误占位，绝不交给网络图片链路。
 */
object NativeReviewCardHtml {
    /** html 中使用安全占位 src；sources 保存占位符到原始 src 的一一映射。 */
    data class Protected(val html: String, val sources: Map<String, String>)

    private val fullStyle = Regex("\"style\"\\s*:\\s*\"full\"", RegexOption.IGNORE_CASE)

    /** 原样保留普通插图及内联 TEXT 图，隔离 full SVG 卡片及独立 native 载体。 */
    fun protect(html: String): Protected {
        val matcher = AppPattern.imgPattern.matcher(html)
        val sources = linkedMapOf<String, String>()
        val result = StringBuilder()
        var end = 0
        var markerIndex = 0
        while (matcher.find()) {
            val src = matcher.group(1) ?: continue
            if (!NativeReviewCard.isNativeSource(src) &&
                (!src.startsWith("data:image/svg+xml", ignoreCase = true) ||
                    !NativeReviewCard.hasMetadata(src) || !fullStyle.containsMatchIn(src))
            ) continue
            var marker: String
            do {
                marker = "native-review-card:${markerIndex++}"
            } while (html.contains(marker)) // 避免与正文自带的标记碰撞，回查时才能还原唯一来源。
            result.append(html, end, matcher.start())
            result.append("<br><img src=\"").append(marker).append("\"><br>")
            sources[marker] = src
            end = matcher.end()
        }
        if (sources.isEmpty()) return Protected(html, emptyMap())
        result.append(html, end, html.length)
        return Protected(result.toString(), sources.toMap())
    }
}
