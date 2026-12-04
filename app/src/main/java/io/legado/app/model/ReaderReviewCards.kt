package io.legado.app.model

import io.legado.app.constant.AppPattern
import io.legado.app.domain.model.ReviewCardPlacement
import io.legado.app.domain.model.ReviewCardRules

/**
 * 基于阅读排版实际使用的规范化段落，生成评论卡片快照并合并加载结果。
 *
 * 段落卡片按移除已有卡片后的正文段落计数定位，其他卡片追加到正文末尾；合并时保留原有空行。
 */
internal object ReaderReviewCards {
    // 可选的网络补充请求不能占用规则测试器明确提供的 30 秒预算。
    const val OPTIONAL_REQUEST_TIMEOUT_MILLIS = 1_200L

    private data class Image(val start: Int, val end: Int, val source: String)

    data class Snapshot(val paragraphs: List<String>, val paragraphCount: Int, val existing: List<ReviewCardPlacement>) {
        /** 请求期间的账号或书籍上下文变化时丢弃卡片结果，但仍校验布局快照并排版当前正文。 */
        suspend fun mergeLoaded(
            visibleKinds: Set<String>,
            validateLayout: suspend () -> Unit,
            load: suspend () -> io.legado.app.domain.model.ReviewCardResult,
        ): List<String> {
            val cards = try {
                load().cards
            } catch (_: io.legado.app.data.repository.ReviewCardContextChangedException) {
                // 正文快照中的已有卡片也可能属于切换前的账号，因此一并剔除。
                emptyList()
            }
            validateLayout()
            return merge(cards, visibleKinds)
        }

        /** 加载结果代表完整选择集；即使成功返回空列表，也必须移除原有卡片。 */
        fun merge(cards: List<ReviewCardPlacement>, visibleKinds: Set<String>): List<String> {
            val selected = cards.filter { it.kind in visibleKinds && NativeReviewCard.parse(it.source)?.kind == it.kind }
                .map { if (it.kind in ReviewCardRules.paragraphKinds) it else it.copy(paragraphIndex = null) }
                .distinctBy { Triple(it.kind, it.paragraphIndex, it.source) }
            val positioned = selected.filter { it.kind in ReviewCardRules.paragraphKinds && it.paragraphIndex in 1..paragraphCount }
                .groupBy { it.paragraphIndex }
            val result = mutableListOf<String>()
            var bodyIndex = 0
            paragraphs.forEach { paragraph ->
                val clean = removeCards(paragraph)
                // 保留有意留空的行；只移除因剔除卡片而变成空白的行。
                if (clean.isNotBlank() || clean == paragraph) {
                    result += clean
                    if (isBodyParagraph(clean)) {
                        bodyIndex++
                        positioned[bodyIndex]?.forEach { result += image(it.source) }
                    }
                }
            }
            selected.filter { it.kind !in ReviewCardRules.paragraphKinds }.forEach { result += image(it.source) }
            return result
        }
    }

    /** 从已规范化的纯文本构造快照；阅读器正式流程使用 `ContentProcessor.textList`。 */
    fun snapshotFromContent(content: String): Snapshot = snapshot(content.split('\n').map { it.trim() })

    /**
     * 为当前规范化段落建立不可变快照，并记录已有卡片及其所在的正文段落序号。
     *
     * 章节标题、图片等非正文段落不计入段落卡片位置；已有卡片解析失败时不会作为有效卡片记录。
     */
    fun snapshot(paragraphs: List<String>): Snapshot {
        var bodyIndex = 0
        val existing = mutableListOf<ReviewCardPlacement>()
        paragraphs.forEach { paragraph ->
            if (isBodyParagraph(removeCards(paragraph))) bodyIndex++
            images(paragraph).forEach { image ->
                NativeReviewCard.parse(image.source)?.let { card ->
                    existing += ReviewCardPlacement(card.kind, image.source,
                        bodyIndex.takeIf { it > 0 && card.kind in ReviewCardRules.paragraphKinds },
                        (card as? NativeReviewCard.Review)?.paragraphId.orEmpty())
                }
            }
        }
        return Snapshot(paragraphs.toList(), bodyIndex, existing.distinctBy { Triple(it.kind, it.paragraphIndex, it.source) })
    }

    private fun removeCards(value: String): String {
        val cards = images(value).filter { NativeReviewCard.parse(it.source) != null }
        if (cards.isEmpty()) return value
        val result = StringBuilder(value)
        cards.asReversed().forEach { result.delete(it.start, it.end) }
        return result.toString()
    }

    private fun isBodyParagraph(value: String): Boolean {
        val text = value.trim()
        if (text.isEmpty() || text.startsWith("<usehtml>", true) || text.startsWith("<html", true) ||
            text.startsWith("<title", true) || text.startsWith("[newpage]", true)) return false
        var withoutImages = text
        images(text).asReversed().forEach { withoutImages = withoutImages.removeRange(it.start, it.end) }
        return withoutImages.isNotBlank()
    }

    private fun images(value: String): List<Image> {
        val result = mutableListOf<Image>()
        val matcher = AppPattern.imgPattern.matcher(value)
        while (matcher.find()) result += Image(matcher.start(), matcher.end(), matcher.group(1))
        // 较早导入的章节可能为相同的图片载体使用单引号。
        SINGLE_IMAGE.findAll(value).forEach { match ->
            if (result.none { match.range.first < it.end && match.range.last >= it.start }) {
                result += Image(match.range.first, match.range.last + 1, match.groupValues[1])
            }
        }
        return result.sortedBy { it.start }
    }

    private fun image(source: String) = "<img src=\"$source\">"
    private val SINGLE_IMAGE = Regex("<img[^>]*src='([^']*)'[^>]*>", RegexOption.IGNORE_CASE)
}
