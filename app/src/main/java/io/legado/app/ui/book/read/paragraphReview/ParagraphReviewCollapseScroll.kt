package io.legado.app.ui.book.read.paragraphReview

import io.legado.app.domain.model.ReviewFilter

/**
 * 本地点击意图，在列表产生下一份快照时消费。
 * 保留触发时的分类与展开状态，避免把无关的数据更新误判为用户收起了对话。
 */
internal class ParagraphReviewCollapseScrollRequest(
    private val rootId: String,
    val filter: ReviewFilter,
    val entries: List<ParagraphReviewListEntry>,
) {
    /** 仅在根评论从展开变为收起时返回其新索引，其他状态变化均返回 null。 */
    fun targetIndex(
        currentEntries: List<ParagraphReviewListEntry>,
        currentFilter: ReviewFilter,
    ): Int? {
        if (filter != currentFilter) return null
        val beforeRoot = entries.firstOrNull { entry ->
            entry is ParagraphReviewListEntry.Root && entry.item.id == rootId
        } as? ParagraphReviewListEntry.Root
        if (beforeRoot?.expanded != true) return null

        val index = currentEntries.indexOfFirst { entry ->
            entry is ParagraphReviewListEntry.Root && entry.item.id == rootId
        }
        if (index < 0) return null
        val root = currentEntries[index] as ParagraphReviewListEntry.Root
        return index.takeIf { !root.expanded }
    }

    companion object {
        /** 只为当前已展开的根评论创建请求；普通展开操作无需恢复滚动锚点。 */
        fun create(
            rootId: String,
            filter: ReviewFilter,
            entries: List<ParagraphReviewListEntry>,
        ): ParagraphReviewCollapseScrollRequest? {
            val rootIsExpanded = entries.any { entry ->
                entry is ParagraphReviewListEntry.Root && entry.item.id == rootId && entry.expanded
            }
            return if (rootIsExpanded) ParagraphReviewCollapseScrollRequest(rootId, filter, entries) else null
        }
    }
}
