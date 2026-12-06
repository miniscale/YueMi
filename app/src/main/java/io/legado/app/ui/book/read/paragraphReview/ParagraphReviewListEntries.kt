package io.legado.app.ui.book.read.paragraphReview

import io.legado.app.domain.model.ParagraphReviewItem

internal enum class ParagraphReviewCardSegment { SINGLE, FIRST, MIDDLE, LAST }

internal sealed interface ParagraphReviewListEntry {
    val key: String
    val contentType: String

    data class Quote(val text: String, val expanded: Boolean) : ParagraphReviewListEntry {
        override val key = "quote"
        override val contentType = "quote"
    }

    data class Root(
        val item: ParagraphReviewItem,
        val expanded: Boolean,
        val hasToggle: Boolean,
        val segment: ParagraphReviewCardSegment,
    ) : ParagraphReviewListEntry {
        override val key = "root:${item.id}"
        override val contentType = "root"
    }

    data class Reply(
        val rootId: String,
        val rootIsGod: Boolean,
        val item: ParagraphReviewItem,
        val expanded: Boolean,
        val hasToggle: Boolean,
        val segment: ParagraphReviewCardSegment,
    ) : ParagraphReviewListEntry {
        override val key = "reply:$rootId:${item.id}"
        override val contentType = "reply"
    }

    data class ReplyToggle(val rootId: String, val rootIsGod: Boolean, val count: Int) : ParagraphReviewListEntry {
        override val key = "toggle:$rootId"
        override val contentType = "reply-toggle"
    }

    data class ReplyFooter(val rootId: String, val rootIsGod: Boolean, val state: ParagraphRepliesState, val empty: Boolean) : ParagraphReviewListEntry {
        override val key = "reply-footer:$rootId"
        override val contentType = "reply-footer"
    }

    // 即使筛选后的页面没有新增行，也要让分页游标变化反映到列表状态中。
    data class Footer(val empty: Boolean, val loading: Boolean, val failed: Boolean, val hasMore: Boolean, val page: Int) : ParagraphReviewListEntry {
        // 首屏占位尾行前插入数据后应更换 key，避免占位行继续充当可见锚点。
        override val key = if (empty) "initial-footer" else "footer"
        override val contentType = "footer"
    }
}

/**
 * 仅提前检查可见锚点之后的三行，给下一页请求留出时间，不遍历完整列表。
 * 布局尚未追上新数据时必须丢弃旧锚点，避免回复收起或换页后错误预取。
 */
internal fun paragraphReviewPrefetchEntries(
    entries: List<ParagraphReviewListEntry>,
    lastVisibleIndex: Int,
    lastVisibleKey: Any,
): List<ParagraphReviewListEntry> {
    if (entries.getOrNull(lastVisibleIndex)?.key != lastVisibleKey) return emptyList()
    val endIndex = minOf(entries.lastIndex, lastVisibleIndex + 3)
    return buildList {
        for (index in lastVisibleIndex + 1..endIndex) {
            val entry = entries[index]
            if (entry is ParagraphReviewListEntry.Footer || entry is ParagraphReviewListEntry.ReplyFooter) add(entry)
        }
    }
}

/** 在引用文本或分页元数据变化时复用已有的对话行投影。 */
internal class ParagraphReviewListProjector {
    private var items: List<ParagraphReviewItem>? = null
    private var replies: Map<String, ParagraphRepliesState>? = null
    private var conversations: List<ParagraphReviewListEntry> = emptyList()

    fun project(state: ParagraphReviewUiState): List<ParagraphReviewListEntry> {
        // UiState 在数据变化时发布新的集合快照；仅元数据变化不会改变对话行。
        if (items !== state.items || replies !== state.replies) {
            conversations = paragraphReviewConversationEntries(state.items, state.replies)
            items = state.items
            replies = state.replies
        }
        return paragraphReviewListEntries(state, conversations)
    }
}

/** 将对话拆成可独立惰性加载的行，同时保持根评论和回复的稳定身份。 */
internal fun paragraphReviewListEntries(
    state: ParagraphReviewUiState,
    conversations: List<ParagraphReviewListEntry> = paragraphReviewConversationEntries(state.items, state.replies),
): List<ParagraphReviewListEntry> = buildList {
    if (state.quote.isNotBlank()) add(ParagraphReviewListEntry.Quote(state.quote, state.quoteExpanded))
    addAll(conversations)
    add(ParagraphReviewListEntry.Footer(
        empty = state.items.isEmpty(), loading = state.loading, failed = state.error != null, hasMore = state.hasMore,
        page = state.page,
    ))
}

private fun paragraphReviewConversationEntries(
    items: List<ParagraphReviewItem>,
    replies: Map<String, ParagraphRepliesState>,
): List<ParagraphReviewListEntry> = buildList {
    items.forEach { root ->
        val repliesState = replies[root.id]
        val expanded = repliesState?.expanded == true
        // 同一组 ID 同时用于预览去重、已知数量统计和展开后的条目合并。
        // ID 重合时以内嵌预览中的对象为准，与数据源优先展示预览的顺序一致。
        val replyIds = HashSet<String>()
        val visibleReplies = ArrayList<ParagraphReviewItem>()
        root.replies.forEach { reply ->
            if (replyIds.add(reply.id)) visibleReplies.add(reply)
        }
        val inlineCount = visibleReplies.size
        repliesState?.items?.forEach { reply ->
            if (replyIds.add(reply.id) && expanded) visibleReplies.add(reply)
        }
        val hiddenCount = (maxOf(0, root.replyCount, replyIds.size) - inlineCount).coerceAtLeast(0)
        val hasToggle = hiddenCount > 0 || expanded
        val hasFooter = expanded || hiddenCount > 0
        add(ParagraphReviewListEntry.Root(root, expanded, hasToggle,
            if (visibleReplies.isEmpty() && !hasFooter) ParagraphReviewCardSegment.SINGLE else ParagraphReviewCardSegment.FIRST))
        visibleReplies.forEachIndexed { index, reply ->
            val segment = if (!hasFooter && index == visibleReplies.lastIndex)
                ParagraphReviewCardSegment.LAST else ParagraphReviewCardSegment.MIDDLE
            add(ParagraphReviewListEntry.Reply(root.id, root.isGod, reply, expanded, hasToggle, segment))
        }
        if (!expanded && hiddenCount > 0) add(ParagraphReviewListEntry.ReplyToggle(root.id, root.isGod, hiddenCount))
        if (expanded) add(ParagraphReviewListEntry.ReplyFooter(root.id, root.isGod, checkNotNull(repliesState), visibleReplies.isEmpty()))
    }
}
