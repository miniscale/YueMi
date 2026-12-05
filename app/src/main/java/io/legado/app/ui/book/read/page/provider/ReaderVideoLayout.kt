package io.legado.app.ui.book.read.page.provider

import io.legado.app.model.ReaderVideoParser
import org.jsoup.parser.Parser

/** 将视频拆成独立排版块；普通段落原样保留，HTML 混排在边界闭合并恢复跨块样式。 */
internal fun splitReaderVideoBlocks(
    contents: List<String>,
    baseUrl: String?,
    htmlStyleEnabled: Boolean,
): List<String> = buildList {
    contents.forEach { content ->
        val trimmed = content.trim()
        val wrapped = htmlStyleEnabled && trimmed.startsWith("<usehtml>") && trimmed.endsWith("</usehtml>")
        val body = if (wrapped) trimmed.removeSurrounding("<usehtml>", "</usehtml>") else content
        val matches = ReaderVideoParser.findAll(body, baseUrl)
        if (matches.isEmpty()) {
            add(content)
            return@forEach
        }
        // 只在显式 HTML 段落收集跨视频边界的祖先标签，避免后半段丢失 b/span 等样式。
        val containers = if (wrapped) {
            Parser.htmlParser().setTrackPosition(true).parseInput(body, "").allElements.mapNotNull { element ->
                val opening = element.sourceRange()
                val closing = element.endSourceRange()
                if (!opening.isTracked || !closing.isTracked) null else HtmlVideoContainer(
                    opening.start().pos(), opening.end().pos(), closing.start().pos(), element.normalName(),
                )
            }.sortedBy { it.start }
        } else emptyList()
        fun appendText(start: Int, end: Int) {
            val text = body.substring(start, end)
            if (text.isBlank()) return
            if (!wrapped) {
                add(text)
                return
            }
            val prefix = containers.filter { it.openEnd <= start && it.closeStart >= start }
                .joinToString("") { body.substring(it.start, it.openEnd) }
            val suffix = containers.filter { it.openEnd <= end && it.closeStart >= end }
                .asReversed().joinToString("") { "</${it.tag}>" }
            add("<usehtml>$prefix$text$suffix</usehtml>")
        }
        var start = 0
        matches.forEach { match ->
            appendText(start, match.start)
            add(ReaderVideoParser.toHtml(match.video))
            start = match.endExclusive
        }
        appendText(start, body.length)
    }
}

/** 尾部纯格式闭合块不占版面；保留空行设置、图片、换行和其他特殊内容的排版语义。 */
internal fun lastReaderVideoContentIndex(contents: List<String>, htmlStyleEnabled: Boolean, keepBlankLine: Boolean): Int =
    contents.indexOfLast { content ->
        val trimmed = content.trim()
        if (trimmed.isEmpty()) {
            keepBlankLine
        } else if (htmlStyleEnabled && trimmed.startsWith("<usehtml>") && trimmed.endsWith("</usehtml>")) {
            val body = Parser.htmlParser().parseInput(trimmed.removeSurrounding("<usehtml>", "</usehtml>"), "").body()
            body.text().isNotBlank() || body.getAllElements().any {
                it !== body && it.normalName() !in emptyVideoFormattingTags
            }
        } else {
            true
        }
    }

private val emptyVideoFormattingTags = setOf("p", "div", "b", "strong", "i", "em", "u", "s", "strike", "span", "font", "small", "big", "sup", "sub", "a")

private data class HtmlVideoContainer(val start: Int, val openEnd: Int, val closeStart: Int, val tag: String)
