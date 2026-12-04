package io.legado.app.ui.book.read.paragraphReview

import io.legado.app.domain.model.ParagraphReviewItem

/**
 * 仅限主线程访问的分页索引；同一 ID 首次出现的条目优先，包括列表项内嵌的回复预览。
 * 已发布的列表快照不会再被修改；空页或全重复页会保留原快照。
 * 切换筛选条件时必须新建累加器，避免旧筛选代次的 ID 把新列表中的条目误判为重复。
 */
internal class ParagraphReviewItemAccumulator(initial: List<ParagraphReviewItem> = emptyList()) {
    private val seenIds = HashSet<String>()
    var items: List<ParagraphReviewItem> = emptyList()
        private set

    init { append(initial) }

    fun append(incoming: List<ParagraphReviewItem>): List<ParagraphReviewItem> {
        var appended: ArrayList<ParagraphReviewItem>? = null
        incoming.forEach { item ->
            if (seenIds.add(item.id)) {
                val target = appended ?: ArrayList<ParagraphReviewItem>(items.size + incoming.size).also {
                    it.addAll(items)
                    appended = it
                }
                target.add(item)
            }
        }
        appended?.let { items = it }
        return items
    }
}
