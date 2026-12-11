package io.legado.app.model

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.parser.Parser
import java.net.URI
import java.net.URLDecoder
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.encodeUtf8

/** 为浏览器图片上下文生成受限且无脚本的 SVG；嵌入的子资源仅允许栅格图像。 */
object WebSvgImage {
    /** 将独立保存的标题图片还原到首行，沿用正文图片的 JSON 选项语法及后续安全转换。 */
    fun withTitleImage(content: String, titleImage: String?): String {
        if (titleImage.isNullOrBlank()) return content
        val end = content.indexOf('\n').takeIf { it >= 0 } ?: content.length
        // 图片选项可能经过格式化；不能让其中的换行变成 Web 标题与正文的分界。
        val source = titleImage.replace("\r", "").replace("\n", "")
        return content.substring(0, end) + "<img src=\"$source\">" + content.substring(end)
    }

    const val MAX_BYTES = 2_097_152
    data class Response(val svg: String)

    /** 仅处理匹配到的图像标签；气泡补充缩放标记、SVG 图片转换为安全格式，其余阅读器原文保持不变。 */
    fun transformContent(content: String, bubbleScale: Float, fetch: (String) -> String?): String {
        require(content.toByteArray().size <= 8_388_608 && bubbleScale.isFinite() && bubbleScale in 0.5f..1.5f)
        val matcher = java.util.regex.Pattern.compile("<img[^>]*src=\"([^\"]*(?:\"[^>]+\\})?)\"[^>]*>").matcher(content)
        val out = StringBuffer()
        var cards = 0
        while (matcher.find()) {
            val raw = matcher.group(1) ?: continue
            var tag = matcher.group()
            if (raw.startsWith("dp:", true) || raw.startsWith("bubble://paragraph")) {
                tag = tag.dropLast(1) + " data-web-bubble-scale=\"$bubbleScale\">"
            } else if (raw.startsWith("data:image/svg+xml", true) || NativeReviewCard.isNativeSource(raw)) {
                require(++cards <= 64)
                val transformed = transformSource(raw, fetch)
                tag = tag.replaceRange(matcher.start(1) - matcher.start(), matcher.end(1) - matcher.start(), transformed)
            }
            matcher.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(tag))
            require(out.length <= 16_777_216)
        }
        matcher.appendTail(out)
        require(out.length <= 16_777_216)
        return out.toString().also { require(it.toByteArray().size <= 16_777_216) }.also { require(it.toByteArray().size <= 16_777_216) }
    }
    private val tags = setOf("svg", "g", "path", "rect", "circle", "ellipse", "line", "polyline", "polygon", "text", "tspan", "defs", "clipPath", "mask", "linearGradient", "radialGradient", "stop", "image", "use", "title", "desc", "filter", "feDropShadow")
    private val attributes = setOf("xmlns", "xmlns:xlink", "id", "x", "y", "x1", "y1", "x2", "y2", "cx", "cy", "r", "rx", "ry", "width", "height", "viewBox", "d", "points", "fill", "fill-opacity", "stroke", "stroke-width", "stroke-opacity", "stroke-linecap", "stroke-linejoin", "opacity", "transform", "clip-path", "clipPathUnits", "mask", "offset", "stop-color", "stop-opacity", "gradientUnits", "gradientTransform", "font-family", "font-size", "font-weight", "text-anchor", "dominant-baseline", "dy", "dx", "preserveAspectRatio", "href", "xlink:href", "filter", "filterUnits", "maskUnits", "letter-spacing", "stdDeviation", "flood-color", "flood-opacity")

    /** 校验远程图像地址格式：仅接受无凭据、无片段且主机有效的 HTTP(S) URL。 */
    fun isRemoteImageUrl(raw: String): Boolean = runCatching {
        require(raw.length <= 4096 && raw.none { it <= ' ' || it == '\u007f' } && !Regex("%0[0-9a-f]|%1[0-9a-f]|%7f", RegexOption.IGNORE_CASE).containsMatchIn(raw))
        val uri = URI(raw)
        uri.scheme in setOf("http", "https") && !uri.host.isNullOrEmpty() && uri.rawUserInfo == null && uri.fragment == null
    }.getOrDefault(false)

    /** 移除可执行或不在白名单内的 SVG 内容；保留片内引用，将 `<image>` 的栅格 data URL 或有效 HTTP(S) URL 交给 fetch 转为受限栅格数据。 */
    fun selfContained(svg: String, fetch: (String) -> String?): String {
        require(svg.toByteArray().size <= MAX_BYTES)
        val doc = Jsoup.parse(svg, "", Parser.xmlParser())
        doc.outputSettings().prettyPrint(false).syntax(Document.OutputSettings.Syntax.xml)
        val root = doc.children().singleOrNull()?.takeIf { it.tagName() == "svg" }
            ?: error("Invalid SVG")
        require(root.getAllElements().size <= 12000)
        listOf("width", "height").forEach { key ->
            root.attr(key).takeIf { it.isNotBlank() && !it.endsWith("%") }?.let {
                val n = it.removeSuffix("px").toDoubleOrNull()
                require(n != null && n.isFinite() && n > 0 && n <= 32768)
            }
        }
        root.attr("viewBox").takeIf { it.isNotBlank() }?.let { value ->
            val box = value.split(Regex("[\\s,]+")).map { it.toDoubleOrNull() }
            require(box.size == 4 && box.all { it != null && it.isFinite() } &&
                box[2]!! > 0 && box[2]!! <= 32768 && box[3]!! > 0 && box[3]!! <= 32768)
        }
        var images = 0
        for (element in root.getAllElements().toList()) {
            require(element.parents().size <= 32)
            // 书源卡片中的链接元素包裹头像或文字；改为无跳转行为的 SVG 分组以保留其内容。
            if (element.tagName() == "a") element.tagName("g")
            if (element.tagName() !in tags) { element.remove(); continue }
            // 将书源内联样式转换为白名单中的 SVG 呈现属性，不保留可执行 CSS。
            element.attr("style").split(';').forEach { declaration ->
                val key = declaration.substringBefore(':').trim()
                if (key in attributes && key !in setOf("href", "xlink:href", "xmlns", "xmlns:xlink")) {
                    element.attr(key, declaration.substringAfter(':', "").trim())
                }
            }
            for (attr in element.attributes().asList()) {
                val value = attr.value
                if (attr.key !in attributes || value.any { it < ' ' || it == '\\' } ||
                    value.contains("/*") || value.contains('@') || value.contains("url(", true) && !Regex("url\\(#[A-Za-z0-9_-]+\\)").matches(value)) {
                    element.removeAttr(attr.key)
                }
            }
            for (key in listOf("href", "xlink:href")) {
                if (!element.hasAttr(key)) continue
                val ref = element.attr(key)
                val embedded = when {
                    ref.startsWith("#") -> ref.takeIf { it.matches(Regex("#[A-Za-z0-9_-]+")) }
                    element.tagName() != "image" -> null
                    ++images > 16 -> null
                    rasterData(ref) -> fetch(ref)?.takeIf(::rasterData)
                    isRemoteImageUrl(ref) -> fetch(ref)?.takeIf(::rasterData)
                    else -> null
                }
                if (embedded == null) element.removeAttr(key) else element.attr(key, embedded)
            }
        }
        // 移除缺少或无法获取资源的头像节点，避免浏览器显示破损图片占位符。
        root.select("image").filter { !it.hasAttr("href") && !it.hasAttr("xlink:href") }.forEach { it.remove() }
        root.attr("xmlns", "http://www.w3.org/2000/svg")
        root.attr("xmlns:xlink", "http://www.w3.org/1999/xlink")
        return root.outerHtml().also { require(it.toByteArray().size <= MAX_BYTES) }
    }

    private fun rasterData(value: String): Boolean = value.length <= 1_400_000 &&
        Regex("data:image/(png|jpeg|gif|webp);base64,[A-Za-z0-9+/=]+", RegexOption.IGNORE_CASE).matches(value)

    /** 仅替换图像部分，原样保留尾部选项（包括段落标记）；此处不执行选项中的脚本。 */
    fun transformSource(raw: String, fetch: (String) -> String?): String {
        if (raw.length > MAX_BYTES) return raw
        val optionStart = Regex(",\\s*(?=\\{)").find(raw)?.range?.first ?: raw.length
        val image = raw.substring(0, optionStart)
        val svg = when {
            NativeReviewCard.isNativeSource(raw) -> nativeSvg(NativeReviewCard.parse(raw) ?: return raw)
            image.startsWith("data:image/svg+xml", true) -> {
                val payload = image.substringAfter(',')
                if (image.substringBefore(',').endsWith(";base64", true)) {
                    payload.decodeBase64()?.utf8() ?: return raw
                } else URLDecoder.decode(payload.replace("+", "%2B"), "UTF-8")
            }
            else -> return raw
        }
        val safe = selfContained(svg, fetch)
        return "data:image/svg+xml;base64," + safe.encodeUtf8().base64() + raw.substring(optionStart)
    }

    private fun nativeSvg(card: NativeReviewCard.Card): String {
        val lines = NativeReviewCard.fallbackText(card).split('\n').flatMap { line ->
            line.chunked(25).ifEmpty { listOf("") }
        }
        val height = 72 + lines.size * 26
        require(height <= 32768)
        val avatar = (card as? NativeReviewCard.AuthorSay)?.avatarUrl.orEmpty()
        fun esc(value: String) = value.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")
        return buildString {
            append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"480\" height=\"$height\" viewBox=\"0 0 480 $height\">")
            if (avatar.isNotBlank()) append("<image x=\"18\" y=\"10\" width=\"36\" height=\"36\" href=\"${esc(avatar)}\"/>")
            lines.forEachIndexed { index, line -> append("<text x=\"18\" y=\"${68 + index * 26}\" font-size=\"18\">${esc(line)}</text>") }
            append("</svg>")
        }
    }
}
