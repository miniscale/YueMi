package io.legado.app.ui.book.read

import io.legado.app.constant.AppPattern
import org.jsoup.parser.Parser
import kotlin.math.abs

/**
 * 隐藏图片标签时使用的无损正文编辑模型，不修改外部正文或阅读设置。
 *
 * 与阅读器共用 [AppPattern.imgPattern]，按可见文本位置保留所有图片标签及原始地址、数据和参数。
 * 标签原样写回 [source]；所有偏移均采用 String/EditText 的 UTF-16 单位。
 */
class ImageTagEditorDocument(source: String) {

    private var snapshot = parse(source)

    /** 当前完整正文，包含所有原有及新插入的隐藏标签，可直接用于保存。 */
    val source: String
        get() {
            val current = snapshot
            current.source?.let { return it }
            return buildSource(current.text, current.tags).also { snapshot = current.copy(source = it) }
        }

    /** 按阅读器的图片规则隐藏所有图片标签后的编辑区文本。 */
    val text: String
        get() = snapshot.text

    /**
     * 替换可见文本的 [start, end) 区间，保留全部隐藏标签及其原有顺序。
     *
     * 起点的旧标签留在插入内容之前，区间内部的标签移至替换内容末尾；可见内容相同时不移动旧锚点。
     * 新粘贴的完整图片标签也会隐藏，并在后续编辑中保留。
     *
     * @throws IllegalArgumentException 区间不在 0..[text].length 内或 start 大于 end。
     */
    fun replace(start: Int, end: Int, replacement: String) {
        val current = snapshot
        require(start in 0..current.text.length && end in start..current.text.length) {
            "Invalid visible range [$start, $end) for length ${current.text.length}"
        }

        val inserted = parse(replacement)
        val sameText = current.text.substring(start, end) == inserted.text
        if (sameText && inserted.tags.isEmpty()) return

        val updatedText = current.text.replaceRange(start, end, inserted.text)
        val replacementEnd = start + inserted.text.length
        val delta = inserted.text.length - (end - start)
        val updatedTags = ArrayList<HiddenTag>(current.tags.size + inserted.tags.size)
        current.tags.filterTo(updatedTags) { it.offset <= start }
        inserted.tags.mapTo(updatedTags) { it.copy(offset = start + it.offset) }
        for (tag in current.tags) {
            if (tag.offset <= start) continue
            val offset = when {
                sameText -> tag.offset
                tag.offset <= end -> replacementEnd
                else -> tag.offset + delta
            }
            updatedTags.add(tag.copy(offset = offset))
        }
        // 相同可见内容也可能带来新标签，需把它们插回未移动的旧锚点之间。
        if (sameText) updatedTags.sortBy { it.offset }

        // 只有编辑附近的可见片段可能补全新标签，已有隐藏图片不参与逐键扫描或复制。
        val scanStart = updatedText.lastIndexOf('>', start - 1) + 1
        val scanEnd = updatedText.indexOf('>', replacementEnd).let {
            if (it < 0) updatedText.length else it + 1
        }
        snapshot = hideCompletedTags(updatedText, updatedTags, scanStart, scanEnd)
    }

    /**
     * 把完整源偏移映射到可见文本偏移；隐藏标签内及其两端均映射到该标签的锚点。
     *
     * @throws IllegalArgumentException [sourceOffset] 不在 0..[source].length 内。
     */
    fun visibleOffset(sourceOffset: Int): Int {
        val current = snapshot
        val sourceLength = current.source?.length ?: current.text.length + current.tags.sumOf { it.source.length }
        require(sourceOffset in 0..sourceLength) {
            "Invalid source offset $sourceOffset for length $sourceLength"
        }
        var hiddenLength = 0
        for (tag in current.tags) {
            val tagStart = tag.offset + hiddenLength
            if (sourceOffset <= tagStart) break
            if (sourceOffset < tagStart + tag.source.length) return tag.offset
            hiddenLength += tag.source.length
        }
        return sourceOffset - hiddenLength
    }

    /**
     * 把可见偏移映射到完整源偏移；同一锚点上有标签时，返回全部标签之后的位置。
     *
     * @throws IllegalArgumentException [visibleOffset] 不在 0..[text].length 内。
     */
    fun sourceOffset(visibleOffset: Int): Int {
        val current = snapshot
        require(visibleOffset in 0..current.text.length) {
            "Invalid visible offset $visibleOffset for length ${current.text.length}"
        }
        var offset = visibleOffset
        for (tag in current.tags) {
            if (tag.offset > visibleOffset) break
            offset += tag.source.length
        }
        return offset
    }

    /**
     * Maps a rendered page's first text back to source, ignoring HTML, image payloads and whitespace.
     *
     * [fallback] is a UTF-16 position in decoded text with whitespace retained, never a source offset.
     * Whole-page context disambiguates repeated paragraphs; their proximity is compared in that same
     * coordinate space. Empty or unmatched pages map the hint through the same source projection.
     */
    fun sourceOffsetForPage(pageText: String, fallback: Int): Int {
        val current = snapshot
        val projected = StringBuilder(current.text.length)
        val offsets = IntArray(current.text.length)
        val layoutPositions = IntArray(current.text.length)
        val hint = fallback.coerceAtLeast(0)
        var layoutLength = 0
        var hintSourceOffset: Int? = null
        var index = 0
        var tagIndex = 0
        var hiddenLength = 0
        while (index < current.text.length) {
            while (tagIndex < current.tags.size && current.tags[tagIndex].offset <= index) {
                hiddenLength += current.tags[tagIndex++].source.length
            }
            val char = current.text[index]
            if (char == '<' && current.text.getOrNull(index + 1)?.let {
                    it.isLetter() || it in "/!?"
                } == true
            ) {
                var end = index + 1
                var quote: Char? = null
                while (end < current.text.length) {
                    val next = current.text[end]
                    if (quote != null) {
                        if (next == quote) quote = null
                    } else if (next == '\'' || next == '"') {
                        quote = next
                    } else if (next == '>') break
                    end++
                }
                if (end < current.text.length) {
                    index = end + 1
                    continue
                }
            }
            var decoded = char.toString()
            var consumed = 1
            if (char == '&') {
                // Entity candidates are at most 32 UTF-16 units; scanning the entire remainder
                // for every bare '&' makes opening an editor on such text quadratic.
                val limit = minOf(index + 32, current.text.lastIndex)
                var end = index + 1
                while (end <= limit && current.text[end].let {
                        it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '#'
                    }) end++
                if (end in index + 2..limit && current.text[end] == ';') {
                    val entity = current.text.substring(index, end + 1)
                    val value = Parser.unescapeEntities(entity, false)
                    if (value != entity) {
                        decoded = value
                        consumed = entity.length
                    }
                }
            }
            for (value in decoded) {
                if (hintSourceOffset == null && layoutLength >= hint) {
                    hintSourceOffset = index + hiddenLength
                }
                if (!value.isWhitespace()) {
                    offsets[projected.length] = index + hiddenLength
                    layoutPositions[projected.length] = layoutLength
                    projected.append(value)
                }
                layoutLength++
            }
            index += consumed
        }
        val query = pageText.filterNot(Char::isWhitespace)
        val sourceLength = current.source?.length ?: current.text.length + current.tags.sumOf { it.source.length }
        val mappedHint = hintSourceOffset ?: sourceLength
        if (query.isEmpty()) return mappedHint
        // Only page prefixes are candidates: a longer later paragraph must never replace page start.
        val prefixes = (listOf(query.length) + listOf(64, 32, 16, 8).filter { it < query.length }).distinct()
        for (length in prefixes) {
            val prefix = query.take(length)
            var match = projected.indexOf(prefix)
            var best = -1
            var distance = Long.MAX_VALUE
            while (match >= 0) {
                val candidateDistance = abs(layoutPositions[match].toLong() - hint)
                if (candidateDistance < distance) {
                    best = match
                    distance = candidateDistance
                }
                match = projected.indexOf(prefix, match + 1)
            }
            if (best >= 0) return offsets[best]
        }
        return mappedHint
    }

    private fun buildSource(text: String, tags: List<HiddenTag>): String = buildString(
        text.length + tags.sumOf { it.source.length }
    ) {
        var offset = 0
        for (tag in tags) {
            append(text, offset, tag.offset)
            append(tag.source)
            offset = tag.offset
        }
        append(text, offset, text.length)
    }

    private fun hideCompletedTags(
        text: String,
        tags: List<HiddenTag>,
        scanStart: Int,
        scanEnd: Int
    ): Snapshot {
        val matcher = AppPattern.imgPattern.matcher(text).region(scanStart, scanEnd)
        if (!matcher.find()) return Snapshot(null, text, tags)
        val visible = StringBuilder(text.length)
        val hidden = ArrayList<HiddenTag>(tags.size + 1)
        var cursor = 0
        var removed = 0
        var tagIndex = 0
        do {
            val start = matcher.start()
            val end = matcher.end()
            // 未完成标签中夹着旧图片时，需按真实源顺序解释；普通输入不会进入此慢路径。
            if (tags.any { it.offset > start && it.offset < end }) {
                return parse(buildSource(text, tags))
            }
            visible.append(text, cursor, start)
            while (tagIndex < tags.size && tags[tagIndex].offset <= start) {
                val tag = tags[tagIndex++]
                hidden.add(tag.copy(offset = tag.offset - removed))
            }
            hidden.add(HiddenTag(start - removed, matcher.group()))
            removed += end - start
            cursor = end
        } while (matcher.find())
        visible.append(text, cursor, text.length)
        while (tagIndex < tags.size) {
            val tag = tags[tagIndex++]
            hidden.add(tag.copy(offset = tag.offset - removed))
        }
        return Snapshot(null, visible.toString(), hidden)
    }

    private fun parse(source: String): Snapshot {
        val tags = ArrayList<HiddenTag>()
        val text = StringBuilder()
        val matcher = AppPattern.imgPattern.matcher(source)
        var offset = 0
        while (matcher.find()) {
            text.append(source, offset, matcher.start())
            tags.add(HiddenTag(text.length, matcher.group()))
            offset = matcher.end()
        }
        if (tags.isEmpty()) return Snapshot(source, source, emptyList())
        text.append(source, offset, source.length)
        return Snapshot(source, text.toString(), tags)
    }

    private data class HiddenTag(val offset: Int, val source: String)

    private data class Snapshot(
        val source: String?,
        val text: String,
        val tags: List<HiddenTag>,
    )
}
