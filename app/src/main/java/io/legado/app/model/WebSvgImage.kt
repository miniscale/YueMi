package io.legado.app.model

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.parser.Parser
import java.net.URI
import java.net.URLDecoder
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.encodeUtf8

/** Bounded, inert SVG export for browser image contexts, with raster-only embedded subresources. */
object WebSvgImage {
    const val MAX_BYTES = 2_097_152
    data class Response(val svg: String)

    /** Rewrites only source spans; raw reader markup/options remain byte-for-byte outside images. */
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

    fun isRemoteImageUrl(raw: String): Boolean = runCatching {
        require(raw.length <= 4096 && raw.none { it <= ' ' || it == '\u007f' } && !Regex("%0[0-9a-f]|%1[0-9a-f]|%7f", RegexOption.IGNORE_CASE).containsMatchIn(raw))
        val uri = URI(raw)
        uri.scheme in setOf("http", "https") && !uri.host.isNullOrEmpty() && uri.rawUserInfo == null && uri.fragment == null
    }.getOrDefault(false)

    /** Strips executable markup and every external reference; fetch receives only validated HTTP(S). */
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
            // Link wrappers in source cards contain the actual avatar/text; make them inert groups.
            if (element.tagName() == "a") element.tagName("g")
            if (element.tagName() !in tags) { element.remove(); continue }
            // Inline source styles become presentation attributes, never executable CSS.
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
        // Missing/unavailable avatars must not leave a browser broken-image glyph.
        root.select("image").filter { !it.hasAttr("href") && !it.hasAttr("xlink:href") }.forEach { it.remove() }
        root.attr("xmlns", "http://www.w3.org/2000/svg")
        root.attr("xmlns:xlink", "http://www.w3.org/1999/xlink")
        return root.outerHtml().also { require(it.toByteArray().size <= MAX_BYTES) }
    }

    private fun rasterData(value: String): Boolean = value.length <= 1_400_000 &&
        Regex("data:image/(png|jpeg|gif|webp);base64,[A-Za-z0-9+/=]+", RegexOption.IGNORE_CASE).matches(value)

    /** Preserves the inert URL options (including paragraph marker) after replacing only the image. */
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
