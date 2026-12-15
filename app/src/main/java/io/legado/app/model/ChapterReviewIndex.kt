package io.legado.app.model

import io.legado.app.ui.book.read.page.entities.TextChapter
import io.legado.app.ui.book.read.page.entities.column.ImageColumn
import io.legado.app.ui.book.read.page.provider.ChapterProvider
import okio.ByteString.Companion.decodeBase64
import java.net.URLDecoder

/** 保留点击时需要的原始载体，界面仅展示摘要和可确定的评论数。 */
internal data class ChapterReviewEntry(
    val id: String, val src: String, val click: String, val count: Long?, val excerpt: String,
)

/** 从已排版的章节建立一次性导航快照，不执行书源动作，也不推算缺少标记的段号。 */
internal object ChapterReviewIndex {
    private val svgNumber = Regex("""<text\b[^>]*>\s*([0-9]{1,19})\s*</text>""", RegexOption.IGNORE_CASE)
    private const val SVG = "data:image/svg+xml;base64,"

    /** 调用方保证排版和续载已经结束。跨页段落直到遇到下一段时才确定摘要。 */
    fun collect(chapter: TextChapter): List<ChapterReviewEntry> {
        val builder = Builder()
        for (page in chapter.pages) for (line in page.lines) {
            builder.line(line.paragraphNum, line.text)
            for (column in line.columns) if (column is ImageColumn) builder.image(column.src, column.click)
        }
        return builder.build()
    }

    internal class Builder {
        private val entries = linkedMapOf<String, ChapterReviewEntry>()
        private val pending = mutableListOf<String>()
        private val text = StringBuilder()
        private var paragraph: Int? = null

        fun line(number: Int, value: String) {
            if (paragraph != number) finishParagraph()
            paragraph = number
            for (char in value) {
                if (text.length >= 80) break
                if (char == ChapterProvider.srcReplaceChar || char == ChapterProvider.reviewChar || char == '\uFFFC') continue
                if (text.isEmpty() && char.isWhitespace()) continue
                text.append(char)
            }
        }

        fun image(src: String, click: String?) {
            val action = ParagraphReviewNavigator.matchingAction(src, click) ?: return
            val id = action.paragraphId
            if (id in entries) return
            entries[id] = ChapterReviewEntry(id, src, action.click, count(src), "")
            pending.add(id)
        }

        private fun finishParagraph() {
            if (pending.isNotEmpty()) {
                val excerpt = text.toString().trimEnd().dropLastWhile { it.isHighSurrogate() }
                for (id in pending) entries[id] = entries.getValue(id).copy(excerpt = excerpt)
                pending.clear()
            }
            text.clear()
        }

        fun build(): List<ChapterReviewEntry> {
            finishParagraph()
            return entries.values.toList()
        }
    }

    private fun count(src: String): Long? {
        if (NativeReviewCard.hasMetadata(src)) return when (val card = NativeReviewCard.parse(src)) {
            is NativeReviewCard.ChapterSay -> card.totalCount
            is NativeReviewCard.AuthorSay -> card.replyCount
            else -> null
        }
        val uri = src.substringBefore(",{")
        val label = when {
            uri.startsWith("dp:") -> uri.removePrefix("dp:")
            uri.startsWith("bubble:") -> {
                val params = uri.substringAfter('?', "").split('&')
                val value = params.firstOrNull { it.startsWith("displayText=") }
                    ?: params.firstOrNull { it.startsWith("num=") } ?: return null
                try { URLDecoder.decode(value.substringAfter('='), "UTF-8") } catch (_: IllegalArgumentException) { return null }
            }
            uri.startsWith(SVG) && uri.length <= 65536 -> {
                val svg = uri.removePrefix(SVG).decodeBase64()?.utf8() ?: return null
                svgNumber.find(svg)?.groupValues?.get(1) ?: return null
            }
            else -> return null
        }
        return label.trim().takeIf { it.all(Char::isDigit) }?.toLongOrNull()
    }
}
