package io.legado.app.model

import io.legado.app.model.NativeReviewCard.AuthorSay
import io.legado.app.model.NativeReviewCard.Card
import io.legado.app.model.NativeReviewCard.ChapterSay

/**
 * 先验证整套绘制计划，再交给阅读页发布，避免翻页后才发现后半张必须回退全文。
 * [measure] 返回实际排版结果和像素高度，包含标题、内边距、头像和当前模板间距。
 * 首片连一项都放不下时，仍交给普通图片的换页逻辑决定起始页。
 */
internal fun <T : Any> paginateReviewCard(
    card: Card,
    remaining: Int,
    pageHeight: Int,
    measure: (Card, Int) -> Pair<T, Int>?,
): List<T>? {
    val whole = measure(card, pageHeight)
    val fullPage = whole?.let { listOf(it.first) }
    if (whole != null && (remaining <= 0 || whole.second <= remaining)) return fullPage
    val count: Int
    val slice: (Int, Int) -> Card
    when (card) {
        is ChapterSay -> {
            count = card.reviews.size
            slice = { start, end -> card.copy(reviews = card.reviews.subList(start, end)) }
        }
        is AuthorSay -> {
            // 保留同片段内的原换行和缩进。群介绍、群名、说明与号码作为一组，避免重复引导语。
            val paragraphs = Regex("[^\\r\\n]+").findAll(card.text)
                .filter { it.value.isNotBlank() }.map { it.range }.toList()
            count = paragraphs.size + if (card.groups.isEmpty()) 0 else 1
            slice = { start, end ->
                val last = end == count
                val textEnd = minOf(end, paragraphs.size)
                card.copy(
                    text = if (start >= textEnd) "" else card.text.substring(
                        paragraphs[start].first, paragraphs[textEnd - 1].last + 1,
                    ),
                    groups = if (last) card.groups else emptyList(),
                    replyCount = if (last) card.replyCount else 0,
                    footer = if (last) card.footer else "",
                )
            }
        }
        is NativeReviewCard.Review -> return fullPage
    }
    if (count < 2) return fullPage

    val pages = mutableListOf<T>()
    var start = 0
    var limit = if (remaining in 1 until pageHeight) remaining else pageHeight
    // 限制异常多短段落产生的布局快照数量，超限保留整卡或原有全文回退。
    while (start < count && pages.size < MAX_CARD_PAGES) {
        var low = start + 1
        var high = if (start == 0) count - 1 else count
        var best: T? = null
        var next = start
        while (low <= high) {
            val end = (low + high) / 2
            val candidate = measure(slice(start, end), limit)
            if (candidate != null) {
                best = candidate.first
                next = end
                low = end + 1
            } else {
                high = end - 1
            }
        }
        if (best == null) {
            if (limit == pageHeight || whole != null) return fullPage
        } else {
            pages.add(best)
            start = next
        }
        limit = pageHeight
    }
    return if (start == count) pages else fullPage
}

private const val MAX_CARD_PAGES = 32
