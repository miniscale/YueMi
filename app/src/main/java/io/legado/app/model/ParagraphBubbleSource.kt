package io.legado.app.model

import android.net.Uri
import android.util.Base64
import androidx.core.text.HtmlCompat
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import java.util.regex.Pattern

/** 阅读页与 Web 接口共用的 `dp:` 段落气泡源解析器，负责生成内部渲染地址并保留点击动作。 */
object ParagraphBubbleSource {
    data class Result(val renderSrc: String, val click: String?)
    private const val PARAGRAPH_BUBBLE_PREFIX = "dp:"
    private val paramPattern = Pattern.compile("\\s*,\\s*(?=\\{)")
    /** 将 `dp:` 源转为内部气泡地址；显式显示文本优先于回退文本，`pclick` 优先于 `click`。 */
    fun parse(src: String): Result {
        val payload = src.substring(PARAGRAPH_BUBBLE_PREFIX.length).trim()
        val optionIndex = payload.indexOf(",{")
        val count = if (optionIndex >= 0) {
            payload.substring(0, optionIndex)
        } else {
            payload
        }.trim()
        val option = if (optionIndex >= 0) {
            GSON.fromJsonObject<Map<String, String>>(payload.substring(optionIndex + 1))
                .getOrNull()
                .orEmpty()
        } else {
            emptyMap()
        }
        val displayText = extractForcedBubbleDisplayText(src, src, option) ?: count
        return encode(src, src, option, displayText)
    }

    /** 普通图片由排版层检查来源。没有文字时保留原图，不能使用 dp 的数字回退。 */
    internal fun fromImage(src: String, renderSrc: String, option: Map<String, String>): Result? {
        val text = extractForcedBubbleDisplayText(src, renderSrc, option) ?: return null
        return encode(src, renderSrc, option, text)
    }

    internal fun clickAction(option: Map<String, String>): String? =
        option.valueIgnoreCase("pclick")?.takeIf { it.isNotBlank() }
            ?: option.valueIgnoreCase("click")?.takeIf { it.isNotBlank() }

    private fun encode(src: String, renderSrc: String, option: Map<String, String>, displayText: String): Result {
        val status = option.valueIgnoreCase("status")?.takeIf { it.isNotBlank() } ?: "normal"
        val displayColor = extractForcedBubbleColor(src, renderSrc, option)
        val colorQuery = displayColor?.let { "&displayColor=${Uri.encode(it)}" }.orEmpty()
        val encodedText = Uri.encode(displayText)
        val encodedStatus = Uri.encode(status)
        val bubbleUrl = "bubble://paragraph?displayText=$encodedText&num=$encodedText&status=$encodedStatus$colorQuery" +
            bubbleBadgeQuery(src, option)
        return Result(ParagraphReviewNavigator.preserveMarker(src, bubbleUrl), clickAction(option))
    }

    private fun bubbleBadgeQuery(src: String, option: Map<String, String>): String {
        val matcher = paramPattern.matcher(src)
        val sourcePart = if (matcher.find()) src.substring(0, matcher.start()) else src
        val svg = decodeDataSvg(sourcePart)
        val type = ParagraphBubbleTemplate.badgeType(option, svg)
        val badge = ParagraphBubbleTemplate.badgeText(option, svg)
        val marker = when {
            type > 0 -> "&badgeType=$type"
            badge.isNotEmpty() -> "&badgeText=${Uri.encode(badge)}"
            else -> return ""
        }
        val color = ParagraphBubbleTemplate.badgeColor(option)
        return marker + color?.let { "&badgeColor=${Uri.encode(it)}" }.orEmpty()
    }

    private fun extractForcedBubbleDisplayText(
        src: String,
        renderSrc: String,
        option: Map<String, String>,
    ): String? {
        listOf("displayText", "num", "\$num", "\${num}", "{{num}}", "count", "text", "label").forEach { key ->
            normalizeForcedBubbleText(option.valueIgnoreCase(key).orEmpty())?.let { return it }
        }
        listOf("click", "pclick", "js").forEach { key ->
            extractForcedBubbleTextFromScript(option.valueIgnoreCase(key).orEmpty())?.let { return it }
        }
        listOf(src, renderSrc).distinct().forEach { source ->
            FORCED_BUBBLE_DISPLAY_PARAM_REGEX.find(source)?.groupValues?.getOrNull(1)?.let {
                normalizeForcedBubbleText(Uri.decode(it))?.let { value -> return value }
            }
            val optionMatcher = paramPattern.matcher(source)
            val sourcePart = if (optionMatcher.find()) {
                source.substring(0, optionMatcher.start())
            } else {
                source
            }
            decodeDataSvg(sourcePart)
                ?.let { extractForcedBubbleTextFromSvg(it) }
                ?.let { return it }
        }
        return null
    }

    /** 从脚本中的 createSvg 或 createSvg2 调用提取第四个参数里的数字字面量，不执行脚本。 */
    private fun extractForcedBubbleTextFromScript(script: String): String? {
        if (script.isBlank()) return null
        return FORCED_BUBBLE_CREATE_SVG_COUNT_REGEX.find(script)
            ?.groupValues
            ?.getOrNull(1)
            ?.let { normalizeForcedBubbleText(it) }
    }

    /** 从 SVG 中提取 <text> 标签内容 */
    private fun extractForcedBubbleTextFromSvg(svg: String): String? {
        val texts = FORCED_BUBBLE_TEXT_REGEX.findAll(svg)
            .mapNotNull { normalizeForcedBubbleText(it.groupValues[1]) }
            .toList()
        return texts.firstOrNull { text -> text.any { it.isDigit() } }
            ?: texts.singleOrNull()
            ?: texts.firstOrNull()
    }

    /** 从图片源中提取气泡颜色 */
    private fun extractForcedBubbleColor(
        src: String,
        renderSrc: String,
        option: Map<String, String>,
    ): String? {
        listOf("displayColor", "color", "\$color", "\${color}", "{{color}}").forEach { key ->
            normalizeForcedBubbleText(option.valueIgnoreCase(key).orEmpty())?.let { return it }
        }
        listOf(src, renderSrc).distinct().forEach { source ->
            FORCED_BUBBLE_COLOR_PARAM_REGEX.find(source)?.groupValues?.getOrNull(1)?.let {
                normalizeForcedBubbleText(Uri.decode(it))?.let { value -> return value }
            }
        }
        return null
    }

    /** 规范化气泡文本：解析 HTML 文本、去除首尾空白，并将结果限制为最多 24 个字符。 */
    private fun normalizeForcedBubbleText(raw: String): String? = HtmlCompat.fromHtml(raw, HtmlCompat.FROM_HTML_MODE_LEGACY)
        .toString()
        .trim()
        .takeIf { it.isNotBlank() }
        ?.take(24)

    /** 解码 `data:image/svg+xml` 数据地址中的 SVG 内容；格式不受支持或解码失败时返回 null。 */
    private fun decodeDataSvg(sourcePart: String): String? {
        if (!sourcePart.startsWith("data:image/svg+xml", ignoreCase = true)) return null
        return runCatching {
            if (sourcePart.contains(";base64,", ignoreCase = true)) {
                val base64 = sourcePart.substringAfter(";base64,")
                String(Base64.decode(base64, Base64.DEFAULT), Charsets.UTF_8)
            } else {
                Uri.decode(sourcePart.substringAfter(",", ""))
            }
        }.getOrNull()
    }

    private fun Map<String, String>.valueIgnoreCase(key: String): String? = entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value

    private val FORCED_BUBBLE_TEXT_REGEX = Regex(
        """<text\b[^>]*>(.*?)</text>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val FORCED_BUBBLE_DISPLAY_PARAM_REGEX = Regex(
        """(?:^|[?&,])(?:displayText|num|\${'$'}num|\${'$'}\{num\}|\{\{num\}\}|count|text|label)=([^&,\s]{1,48})""",
        RegexOption.IGNORE_CASE,
    )
    private val FORCED_BUBBLE_COLOR_PARAM_REGEX = Regex(
        """(?:^|[?&,])(?:displayColor|color|\${'$'}color|\${'$'}\{color\}|\{\{color\}\})=([^&,\s]{1,32})""",
        RegexOption.IGNORE_CASE,
    )
    private val FORCED_BUBBLE_CREATE_SVG_COUNT_REGEX = Regex(
        """createSvg2?\s*\((?:[^,)]*,){3}\s*([0-9]{1,8})""",
        RegexOption.IGNORE_CASE,
    )

}
