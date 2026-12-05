package io.legado.app.model

import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.net.URI
import java.net.URL

/**
 * 在正文清洗、替换与排版之间传递视频元数据。
 *
 * 属性交给 Jsoup 解析，使用源位置只替换视频片段，避免整篇 HTML 重新序列化改变空行、
 * 图片请求选项及特殊正文标记。输出仅保留原生播放器使用的属性，不执行脚本或自动播放。
 */
object ReaderVideoParser {
    private val requestOptions = Regex(",\\s*(?=\\{)")
    private val scheme = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
    private val allowedSchemes = setOf("http", "https", "file", "content", "data")

    /** 视频在原始字符串中的半开区间，供排版器按顺序拆分混排文字与视频。 */
    data class VideoMatch(val start: Int, val endExclusive: Int, val video: ReaderVideo)

    /** 清洗时的正文快照；占位符只使用私用区字符，避免被简繁转换与普通文字替换改写。 */
    class ProtectedContent internal constructor(
        val text: String,
        private val replacements: List<Pair<String, String>>,
    ) {
        /** 在调用方完成正文处理后还原单行视频标签。 */
        fun restore(processed: String): String {
            var result = processed
            replacements.forEach { (placeholder, html) -> result = result.replace(placeholder, html) }
            return result
        }
    }

    /** 读取首个可用视频；优先 video.src，否则按文档顺序选择第一个有可用 src 的 source。 */
    fun parse(html: String, baseUrl: String? = null): ReaderVideo? = findAll(html, baseUrl).firstOrNull()?.video

    /** 返回真实 HTML 视频节点，注释或脚本字符串里的伪标签不会参与排版。 */
    fun findAll(html: String, baseUrl: String? = null): List<VideoMatch> {
        if (!html.contains("<video", ignoreCase = true)) return emptyList()
        val document = Parser.htmlParser().setTrackPosition(true).parseInput(html, "")
        val matches = ArrayList<VideoMatch>()
        var endOfPrevious = 0
        for (element in document.select("video")) {
            val opening = element.sourceRange()
            if (!opening.isTracked) continue
            val start = opening.start().pos()
            val closing = element.endSourceRange()
            // 未闭合标签只替换开始标签，不能把后续普通正文也当作视频吞掉。
            val end = if (closing.isTracked) closing.end().pos() else opening.end().pos()
            if (start < endOfPrevious || start < 0 || end > html.length || end <= start) continue
            val video = fromElement(element, baseUrl) ?: continue
            matches.add(VideoMatch(start, end, video))
            endOfPrevious = end
        }
        return matches
    }

    /** 仅规范化视频片段，其余字符（包括连续空行、特殊图片协议）逐字保留。 */
    fun normalizeHtml(html: String, baseUrl: String? = null): String = replaceVideos(html, findAll(html, baseUrl)) {
        toHtml(it.video)
    }

    /** 在任何会删标签、改引号或转换文字的处理之前调用，最后用 restore 还原。 */
    fun protect(html: String, baseUrl: String? = null): ProtectedContent {
        val matches = findAll(html, baseUrl)
        if (matches.isEmpty()) return ProtectedContent(html, emptyList())
        var prefix = "\uE000"
        while (html.contains(prefix)) prefix += '\uE000'
        val replacements = ArrayList<Pair<String, String>>()
        val protectedText = replaceVideos(html, matches) { match ->
            val number = replacements.size.toString(16).map { ('\uE100'.code + it.digitToInt(16)).toChar() }.joinToString("")
            val placeholder = "$prefix$number\uE001"
            replacements.add(placeholder to toHtml(match.video))
            placeholder
        }
        return ProtectedContent(protectedText, replacements)
    }

    /** 规范标签始终只有一行；转义引号与换行，避免后续按行分段破坏属性。 */
    fun toHtml(video: ReaderVideo): String = buildString {
        append("<video src=\"").append(escapeAttribute(video.src)).append('"')
        video.poster?.let { append(" poster=\"").append(escapeAttribute(it)).append('"') }
        video.title?.let { append(" title=\"").append(escapeAttribute(it)).append('"') }
        video.mimeType?.let { append(" type=\"").append(escapeAttribute(it)).append('"') }
        append("></video>")
    }

    /**
     * 以响应页地址或 EPUB 资源 href 解析媒体地址，保留逗号后的书源请求选项。
     * 不识别的显式协议返回 null，防止将 javascript 等内容交给播放器；无基址时保留相对路径。
     */
    fun resolveUrl(value: String, baseUrl: String? = null): String? {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return null
        val optionsStart = requestOptions.find(trimmed)?.range?.first ?: trimmed.length
        val path = trimmed.substring(0, optionsStart).trim()
        if (path.isEmpty()) return null
        val options = trimmed.substring(optionsStart)
        val explicitScheme = scheme.find(path)?.value?.dropLast(1)?.lowercase()
        if (explicitScheme != null) {
            return if (explicitScheme in allowedSchemes) path + options else null
        }
        if (baseUrl.isNullOrBlank()) return path + options
        val base = baseUrl.substring(0, requestOptions.find(baseUrl)?.range?.first ?: baseUrl.length)
        val resolved = runCatching { URL(URL(base), path).toString() }.getOrElse {
            // EPUB 基址不含协议；空格转义后再解析，避免 URI 拒绝合法资源名。
            runCatching { URI(base.replace(" ", "%20")).resolve(path.replace(" ", "%20")).toString() }
                .getOrDefault(path)
        }
        return resolved + options
    }

    private fun fromElement(element: Element, baseUrl: String?): ReaderVideo? {
        val direct = resolveUrl(element.attr("src"), baseUrl)
        val source = if (direct == null) element.select("source[src]").firstOrNull {
            resolveUrl(it.attr("src"), baseUrl) != null
        } else null
        val src = direct ?: source?.let { resolveUrl(it.attr("src"), baseUrl) } ?: return null
        return ReaderVideo(
            src = src,
            poster = resolveUrl(element.attr("poster"), baseUrl),
            title = element.attr("title").takeIf { it.isNotEmpty() },
            mimeType = (source?.attr("type")?.takeIf { it.isNotBlank() } ?: element.attr("type")).takeIf { it.isNotBlank() },
        )
    }

    private fun replaceVideos(html: String, matches: List<VideoMatch>, replacement: (VideoMatch) -> String): String {
        if (matches.isEmpty()) return html
        return buildString {
            var start = 0
            matches.forEach { match ->
                append(html, start, match.start)
                append(replacement(match))
                start = match.endExclusive
            }
            append(html, start, html.length)
        }
    }

    private fun escapeAttribute(value: String): String = value.replace("&", "&amp;")
        .replace("\"", "&quot;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\r", "&#13;")
        .replace("\n", "&#10;")
}
