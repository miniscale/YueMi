package io.legado.app.ui.book.read.paragraphReview

import io.legado.app.domain.model.ParagraphReviewItem

/**
 * Main-thread confined pagination index. First occurrences win, including inline reply previews.
 * Published snapshots are never mutated; empty or duplicate pages retain the previous snapshot.
 * Use a fresh accumulator when switching filters so IDs from the old generation cannot hide rows.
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
