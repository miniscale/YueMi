package io.legado.app.model

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import kotlin.math.abs
import kotlin.math.min

/**
 * 段落气泡角标解析与渲染所用的纯 JVM 辅助方法。
 *
 * 此对象不读取 Android 状态或应用配置，因此可以通过本地 JVM 测试验证模板及其兼容行为。
 */
object ParagraphBubbleTemplate {

    private val placeholders = Regex(
        """\$\{(displayText|displayColor|badgeText|badgeColor|num|color|badge)\}|\$(displayText|displayColor|badgeText|badgeColor|num|color|badge)\b|\{\{(displayText|displayColor|badgeText|badgeColor|num|color|badge)\}\}""",
        RegexOption.IGNORE_CASE
    )
    private val badgePlaceholder = Regex(
        """\$\{(badgeText|badge)\}|\$(badgeText|badge)\b|\{\{(badgeText|badge)\}\}""",
        RegexOption.IGNORE_CASE
    )

    /**
     * 按优先级解析显式角标文本、配音元数据或可识别的旧版配音 SVG。
     *
     * 只要存在 `badgeText` 或 `badge` 选项就优先采用其值；即使值为空，也表示主动隐藏默认配音标记。
     */
    fun badgeText(options: Map<String, String>, svg: String? = null): String {
        option(options, "badgeText", "badge")?.let { return it }
        val hasAudio = option(options, "hasAudio")?.let {
            it.equals("true", ignoreCase = true) || it == "1"
        } == true
        val audioCount = option(options, "audioCount")?.trim()?.toDoubleOrNull()?.let { it > 0 } == true
        return if (hasAudio || audioCount || isLegacyAudioSvg(svg)) "♪" else ""
    }

    /** 解析参考脚本使用的 SVG 类型角标；存在显式角标文本（包括空值）时不生成类型角标。 */
    fun badgeType(options: Map<String, String>, svg: String? = null): Int {
        if (option(options, "badgeText", "badge") != null) return 0
        option(options, "badgeType", "type")?.let { value ->
            return value.trim().toIntOrNull()?.takeIf { it in 1..2 } ?: 0
        }
        if (svg.isNullOrBlank()) return 0
        return runCatching {
            val document = Jsoup.parse(svg, "", Parser.xmlParser())
            when {
                document.select("path").any { it.attr("d").startsWith("m870.3361,1.8085") } -> 1
                document.select("path").any { it.attr("d").startsWith("m870.1667,1.61252") } -> 2
                else -> 0
            }
        }.getOrDefault(0)
    }

    /** 从 `badgeColor` 选项读取可选的角标颜色；未配置时返回 null。 */
    fun badgeColor(options: Map<String, String>): String? = option(options, "badgeColor")

    /**
     * 用文本和颜色替换支持的占位符，并将替换值按 XML 文本转义。
     *
     * [badgeType] 为 1 或 2 时始终叠加对应的类型图标；否则仅当模板没有角标占位符且 [badgeText] 非空时才叠加文本角标。颜色是否合法由调用方负责校验。
     */
    fun render(
        template: String,
        text: String,
        color: String,
        badgeText: String = "",
        badgeColor: String = color,
        badgeType: Int = 0,
        audioBadgeSvgTemplate: String? = null
    ): String {
        val values = mapOf(
            "displaytext" to text,
            "num" to text,
            "displaycolor" to color,
            "color" to color,
            "badge" to badgeText,
            "badgetext" to badgeText,
            "badgecolor" to badgeColor
        )
        val substituted = placeholders.replace(template) { match ->
            val name = match.groupValues.drop(1).first { it.isNotEmpty() }.lowercase()
            escapeXml(values.getValue(name))
        }
        if (badgeType in 1..2) return addTypeBadgeOverlay(substituted, badgeType, badgeColor)
        val hasBadgePlaceholder = badgePlaceholder.containsMatchIn(template)
        if (hasBadgePlaceholder || badgeText.isEmpty()) return substituted
        return if (badgeText == "♪") {
            addAudioBadgeOverlay(substituted, badgeColor, audioBadgeSvgTemplate)
        } else {
            addBadgeOverlay(substituted, badgeText, badgeColor)
        }
    }

    /**
     * 导出浏览器 SVG；仅兼容已知旧圆气泡中按 Android 字母基线定位的数字。
     *
     * AndroidSVG 1.4 忽略 dominant-baseline，旧模板的 y=650 已补偿数字高度；
     * 浏览器识别 middle 后会再次下移。严格匹配旧几何与文字属性，避免改写自定义布局。
     */
    fun renderForWeb(
        template: String,
        text: String,
        color: String,
        badgeText: String = "",
        badgeColor: String = color,
        badgeType: Int = 0,
        audioBadgeSvgTemplate: String? = null,
    ): String {
        val compatible = runCatching {
            val document = Jsoup.parse(template, "", Parser.xmlParser())
            val root = document.children().singleOrNull() ?: return@runCatching template
            if (root.tagName() != "svg" || root.attr("viewBox") != "0 0 1024 1024" ||
                root.hasAttr("style") || root.hasAttr("transform") || root.select("style").isNotEmpty()
            ) return@runCatching template
            val children = root.children()
            if (children.size != 2 || children[0].tagName() != "path" || children[1].tagName() != "text" ||
                !children[0].attr("d").startsWith("M475.9552 42.00448A473.55904 473.55904")
            ) return@runCatching template
            val label = children[1]
            if (label.attr("x") != "510" || label.attr("y") != "650" ||
                label.attr("font-size") != "425" || label.attr("dominant-baseline") != "middle" ||
                label.attr("text-anchor") != "middle" || label.attr("font-family") != "Arial, sans-serif" ||
                label.children().isNotEmpty() ||
                listOf("style", "transform", "dx", "dy", "rotate").any(label::hasAttr)
            ) return@runCatching template
            label.removeAttr("dominant-baseline")
            document.outputSettings().syntax(org.jsoup.nodes.Document.OutputSettings.Syntax.xml).prettyPrint(false)
            document.outerHtml()
        }.getOrDefault(template)
        return render(compatible, text, color, badgeText, badgeColor, badgeType, audioBadgeSvgTemplate)
    }

    private fun option(options: Map<String, String>, vararg names: String): String? {
        names.forEach { name ->
            options.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.let { return it.value }
        }
        return null
    }

    private fun isLegacyAudioSvg(svg: String?): Boolean {
        if (svg.isNullOrBlank()) return false
        return runCatching {
            val root = Jsoup.parse(svg, "", Parser.xmlParser()).children().firstOrNull() ?: return false
            val viewBox = root.attr("viewBox").split(Regex("[\\s,]+"))
                .mapNotNull { it.toDoubleOrNull() }
            if (viewBox.size != 4 || viewBox[0] != 0.0 || viewBox[1] != 0.0 ||
                viewBox[2] != 1024.0 || viewBox[3] != 1024.0
            ) return false

            val hasBadgeCircle = root.children().any { child ->
                child.tagName().equals("circle", ignoreCase = true) &&
                    closeTo(child.attr("cx"), 800.0) &&
                    closeTo(child.attr("cy"), 200.0) &&
                    closeTo(child.attr("r"), 150.0)
            }
            val nestedAudioSvg = root.children().firstOrNull { child ->
                child.tagName().equals("svg", ignoreCase = true) &&
                    closeTo(child.attr("x"), 717.5) &&
                    closeTo(child.attr("y"), 117.5) &&
                    closeTo(child.attr("width"), 165.0) &&
                    closeTo(child.attr("height"), 165.0) &&
                    child.attr("viewBox").split(Regex("[\\s,]+"))
                        .mapNotNull(String::toDoubleOrNull) == listOf(0.0, 0.0, 1024.0, 1024.0) &&
                    child.children().any {
                        it.tagName().equals("path", ignoreCase = true) &&
                            it.attr("d").trim().startsWith("M122.709333 626.432")
                    }
            }
            hasBadgeCircle && nestedAudioSvg != null
        }.getOrDefault(false)
    }

    private fun closeTo(value: String, expected: Double): Boolean =
        value.toDoubleOrNull()?.let { abs(it - expected) < 0.01 } == true

    private fun addBadgeOverlay(svg: String, label: String, color: String): String {
        return runCatching {
            val document = Jsoup.parse(svg, "", Parser.xmlParser())
            val root = document.children().firstOrNull { it.isSvgTag("svg") }
                ?: return svg
            val bounds = viewBoxBounds(root) ?: run {
                val width = root.attr("width").toSvgLength() ?: 64.0
                val height = root.attr("height").toSvgLength() ?: 64.0
                Bounds(0.0, 0.0, width, height)
            }
            val radius = min(bounds.width, bounds.height) * 150.0 / 1024.0
            val cx = bounds.x + bounds.width * 0.8
            val cy = bounds.y + bounds.height * 0.2
            if (!radius.isFinite() || radius <= 0.0 || !cx.isFinite() || !cy.isFinite()) return svg
            val prefix = root.tagName().substringBeforeLast(':', "")
                .takeIf { it.isNotEmpty() }
                ?.plus(":")
                .orEmpty()
            root.appendElement("${prefix}circle")
                .attr("cx", cx.svgNumber())
                .attr("cy", cy.svgNumber())
                .attr("r", radius.svgNumber())
                .attr("fill", color)
            root.appendElement("${prefix}text")
                .attr("x", cx.svgNumber())
                .attr("y", cy.svgNumber())
                .attr("fill", "white")
                .attr("font-size", (radius * 1.2).svgNumber())
                .attr("text-anchor", "middle")
                .attr("dominant-baseline", "central")
                .appendChild(org.jsoup.nodes.TextNode(label))
            document.outputSettings()
                .syntax(org.jsoup.nodes.Document.OutputSettings.Syntax.xml)
                .prettyPrint(false)
            document.outerHtml()
        }.getOrDefault(svg)
    }

    /** 与气泡模板分离的默认配音角标 SVG，供未配置自定义角标模板时回退使用。 */
    fun defaultAudioBadgeSvgTemplate(): String = """
        <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 330 330">
          <circle cx="165" cy="165" r="150" fill="none" stroke="${'$'}{badgeColor}" stroke-width="30"/>
          <svg x="60" y="60" width="210" height="210" viewBox="0 0 1024 1024">
            <path d="M122.709333 626.432c0 27.050667-24.96 48.512-57.216 48.512S11.562667 653.312 11.562667 621.013333v-161.749333c0-26.88 21.632-53.930667 53.930666-53.930667 27.050667 0 57.216 21.632 57.216 53.930667v167.168z m217.258667 129.28c0 32.298667-24.96 53.930667-57.216 53.930667-32.298667 0-53.930667-21.632-53.930667-53.930667V324.736c0-26.88 21.461333-53.930667 53.930667-53.930667 26.88 0 57.216 21.461333 57.216 53.930667v430.976z m215.466667 107.690667c0 32.256-21.461333 53.930667-53.930667 53.930666-32.298667 0-53.930667-21.461333-53.930667-53.930666V217.088c0-27.050667 21.632-53.930667 53.930667-53.930667 27.050667 0 53.930667 21.461333 53.930667 53.930667v646.314667z m218.965333-107.690667c0 32.298667-21.632 53.930667-53.930667 53.930667-32.256 0-53.930667-21.632-53.930666-53.930667V324.736c0-26.88 21.632-53.930667 53.930666-53.930667 26.88 0 53.930667 21.461333 53.930667 53.930667v430.976z m215.338667-129.28c0 27.050667-21.461333 48.512-53.930667 48.512-32.298667 0-53.930667-21.632-53.930667-53.930667v-161.749333c0-26.88 21.632-53.930667 53.930667-53.930667 27.050667 0 53.930667 21.632 53.930667 53.930667v167.168z" fill="${'$'}{badgeColor}"/>
          </svg>
        </svg>
    """.trimIndent()

    private fun addAudioBadgeOverlay(svg: String, color: String, template: String?): String = runCatching {
        val document = Jsoup.parse(svg, "", Parser.xmlParser())
        val root = document.children().firstOrNull { it.isSvgTag("svg") } ?: return@runCatching svg
        val bounds = viewBoxBounds(root) ?: Bounds(
            0.0, 0.0,
            root.attr("width").let { if (it.isBlank()) 64.0 else it.toSvgLength() ?: return@runCatching svg },
            root.attr("height").let { if (it.isBlank()) 64.0 else it.toSvgLength() ?: return@runCatching svg }
        )
        fun parseBadge(value: String): Element? {
            val badge = Jsoup.parse(value, "", Parser.xmlParser()).children().singleOrNull()
                ?.takeIf { it.isSvgTag("svg") && it.children().isNotEmpty() } ?: return null
            if (viewBoxBounds(badge) == null) {
                if (badge.hasAttr("viewBox")) return null
                val width = badge.attr("width").toSvgLength() ?: return null
                val height = badge.attr("height").toSvgLength() ?: return null
                badge.attr("viewBox", "0 0 ${width.svgNumber()} ${height.svgNumber()}")
            }
            return badge
        }
        val source = template?.takeIf { it.isNotBlank() }?.let(::parseBadge)?.outerHtml()
            ?: defaultAudioBadgeSvgTemplate()
        val badge = parseBadge(render(source, "", color, badgeColor = color)) ?: return@runCatching svg
        val scale = min(bounds.width, bounds.height) / 1024.0
        // 内联气泡需要清晰可见的配音标记；尺寸预留描边空间并控制在画布内，留白按半径计算以免裁切。
        val badgeSize = 380.0 * scale
        val badgeRadius = badgeSize / 2.0
        val inset = badgeRadius + 16.0 * scale
        val cx = bounds.x + bounds.width - inset
        val cy = bounds.y + inset
        val prefix = root.tagName().substringBeforeLast(':', "").let { if (it.isEmpty()) "" else "$it:" }
        var maskId = "paragraphAudioBadgeMask"
        while (root.getElementsByAttributeValue("id", maskId).isNotEmpty()) maskId += "_"
        val graphics = root.children().filter {
            it.tagName().substringAfterLast(':').lowercase() !in setOf("defs", "title", "desc", "metadata", "style")
        }.toList()
        val group = root.appendElement("${prefix}g").attr("mask", "url(#$maskId)")
        graphics.forEach(group::appendChild)
        val mask = root.appendElement("${prefix}defs").appendElement("${prefix}mask")
            .attr("id", maskId).attr("maskUnits", "userSpaceOnUse")
            .attr("x", bounds.x.svgNumber()).attr("y", bounds.y.svgNumber())
            .attr("width", bounds.width.svgNumber()).attr("height", bounds.height.svgNumber())
        mask.appendElement("${prefix}rect").attr("fill", "white")
            .attr("x", bounds.x.svgNumber()).attr("y", bounds.y.svgNumber())
            .attr("width", bounds.width.svgNumber()).attr("height", bounds.height.svgNumber())
        mask.appendElement("${prefix}circle").attr("fill", "black")
            .attr("cx", cx.svgNumber()).attr("cy", cy.svgNumber())
            .attr("r", (badgeRadius + 10.0 * scale).svgNumber())
        badge.attr("xmlns", "http://www.w3.org/2000/svg").attr("data-audio-badge", "true")
            .attr("x", (cx - badgeRadius).svgNumber()).attr("y", (cy - badgeRadius).svgNumber())
            .attr("width", badgeSize.svgNumber()).attr("height", badgeSize.svgNumber())
        root.appendChild(badge)
        document.outputSettings().syntax(org.jsoup.nodes.Document.OutputSettings.Syntax.xml).prettyPrint(false)
        document.outerHtml()
    }.getOrDefault(svg)

    private fun addTypeBadgeOverlay(svg: String, type: Int, color: String): String = runCatching {
        val document = Jsoup.parse(svg, "", Parser.xmlParser())
        val root = document.children().firstOrNull { it.isSvgTag("svg") } ?: return@runCatching svg
        val bounds = viewBoxBounds(root) ?: Bounds(
            0.0, 0.0,
            root.attr("width").let { if (it.isBlank()) 64.0 else it.toSvgLength() ?: return@runCatching svg },
            root.attr("height").let { if (it.isBlank()) 64.0 else it.toSvgLength() ?: return@runCatching svg }
        )
        val scale = min(bounds.width, bounds.height) / 1024.0
        val cx = bounds.x + bounds.width - 150.0 * scale
        val cy = bounds.y + 150.0 * scale
        val prefix = root.tagName().substringBeforeLast(':', "").let {
            if (it.isEmpty()) "" else "$it:"
        }
        var maskId = "paragraphBadgeMask"
        while (root.getElementsByAttributeValue("id", maskId).isNotEmpty()) maskId += "_"
        val graphics = root.children().filter {
            it.tagName().substringAfterLast(':').lowercase() !in setOf("defs", "title", "desc", "metadata", "style")
        }.toList()
        // 在原变换之外应用遮罩，旋转或平移过的自定义气泡也能留出同一角标位置。
        val group = root.appendElement("${prefix}g").attr("mask", "url(#$maskId)")
        graphics.forEach(group::appendChild)
        val mask = root.appendElement("${prefix}defs").appendElement("${prefix}mask")
            .attr("id", maskId).attr("maskUnits", "userSpaceOnUse")
            .attr("x", bounds.x.svgNumber()).attr("y", bounds.y.svgNumber())
            .attr("width", bounds.width.svgNumber()).attr("height", bounds.height.svgNumber())
        mask.appendElement("${prefix}rect").attr("fill", "white")
            .attr("x", bounds.x.svgNumber()).attr("y", bounds.y.svgNumber())
            .attr("width", bounds.width.svgNumber()).attr("height", bounds.height.svgNumber())
        mask.appendElement("${prefix}circle").attr("fill", "black")
            .attr("cx", cx.svgNumber()).attr("cy", cy.svgNumber())
            .attr("r", (222.0 * scale).svgNumber())
        root.appendElement("${prefix}path").attr("fill", color)
            .attr("d", if (type == 1) CHECK_BADGE_PATH else USER_BADGE_PATH)
            .attr("transform", "translate(${(bounds.x + bounds.width - 1024.0 * scale).svgNumber()} ${bounds.y.svgNumber()}) scale(${scale.svgNumber()})")
        document.outputSettings().syntax(org.jsoup.nodes.Document.OutputSettings.Syntax.xml).prettyPrint(false)
        document.outerHtml()
    }.getOrDefault(svg)

    // 与番茄参考脚本的 type=1/2 路径一致，使用 1024 坐标系以适配任意 viewBox。
    private const val CHECK_BADGE_PATH = "m870.3361,1.8085c83.94048,0 151.99723,68.43276 151.99723,152.837s-68.05676,152.837 -151.99723,152.837s-151.99723,-68.43276 -151.99723,-152.837s68.05676,-152.837 151.99723,-152.837zm82.39517,94.61884a18.99965,19.10462 0 0 0 -26.86551,-0.48398l-79.60855,77.24637l-31.4761,-29.67585l-1.48197,-1.2609a18.99965,19.10462 0 0 0 -24.50955,29.14092l41.72324,39.33006l1.49464,1.27364c4.20525,3.22232 9.42383,4.43228 14.38907,3.66809c5.6619,0.87882 11.65312,-0.82786 16.08637,-5.13278l89.76703,-87.09162l1.32998,-1.42648a18.99965,19.10462 0 0 0 -0.84864,-25.58746l-0.00001,0z"
    private const val USER_BADGE_PATH = "m870.1667,1.61252c-83.66081,0 -152.09466,68.95891 -152.09466,153.1448s68.43385,152.96978 152.09466,152.96978s152.09466,-68.78389 152.09466,-152.96978s-68.43385,-153.1448 -152.09466,-153.1448zm0,46.03096c25.90335,0 45.68091,19.77756 45.68091,45.85593s-19.77756,45.85593 -45.68091,45.85593s-45.68091,-19.77756 -45.68091,-45.85593c0.17502,-26.07838 19.77756,-45.85593 45.68091,-45.85593zm0,217.37811c-37.97991,0 -71.58425,-19.77756 -91.18678,-49.00633c0,-30.62896 60.90788,-47.43113 91.18678,-47.43113s91.18678,16.80217 91.18678,47.43113c-19.60253,29.05375 -53.03186,49.00633 -91.18678,49.00633z"

    private fun Element.isSvgTag(localName: String): Boolean =
        tagName().substringAfterLast(':').equals(localName, ignoreCase = true)

    private fun viewBoxBounds(root: Element): Bounds? {
        val values = root.attr("viewBox").split(Regex("[\\s,]+"))
            .mapNotNull(String::toDoubleOrNull)
        if (values.size != 4 || values.any { !it.isFinite() } || values[2] <= 0 || values[3] <= 0) {
            return null
        }
        return Bounds(values[0], values[1], values[2], values[3])
    }

    private fun String.toSvgLength(): Double? {
        val match = Regex("""([+-]?(?:\d+(?:\.\d*)?|\.\d+)(?:[eE][+-]?\d+)?)(px|in|cm|mm|pt|pc|q)?""")
            .matchEntire(trim()) ?: return null
        // 缺少 viewBox 时，按 96 DPI 将绝对尺寸换算为像素，以计算角标位置。
        val factor = when (match.groupValues[2]) {
            "", "px" -> 1.0
            "in" -> 96.0
            "cm" -> 96.0 / 2.54
            "mm" -> 96.0 / 25.4
            "pt" -> 96.0 / 72.0
            "pc" -> 16.0
            "q" -> 96.0 / 101.6
            else -> return null
        }
        return (match.groupValues[1].toDoubleOrNull()?.times(factor))
            ?.takeIf { it.isFinite() && it > 0 }
    }

    private fun Double.svgNumber(): String = toString()

    private fun escapeXml(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private data class Bounds(val x: Double, val y: Double, val width: Double, val height: Double)
}
