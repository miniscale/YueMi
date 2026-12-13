package io.legado.app.ui.book.read.paragraphReview

import androidx.compose.runtime.Immutable
import io.legado.app.domain.model.ParagraphReviewItem

internal enum class ParagraphReviewCardSegment { SINGLE, FIRST, MIDDLE, LAST }

@Immutable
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

/** 只保留当前列表的行和每个会话的起止下标，分页时复用未变化的会话。 */
internal class ParagraphReviewListProjector {
    private var current = ConversationRows(emptyList(), emptyMap())

    fun project(state: ParagraphReviewUiState): List<ParagraphReviewListEntry> {
        if (current.items !== state.items || current.replies !== state.replies) {
            current = ConversationRows(state.items, state.replies, current)
        }
        return paragraphReviewListEntries(state, current.rows)
    }
}

/** 累加器只追加新对象。重排或同 ID 替换时按实例复核，避免沿用旧内容和回复状态。 */
private class ConversationRows(
    val items: List<ParagraphReviewItem>,
    val replies: Map<String, ParagraphRepliesState>,
    previous: ConversationRows? = null,
) {
    private val starts = IntArray(items.size + 1)
    val rows: List<ParagraphReviewListEntry> = buildList(items.size) {
        items.forEachIndexed { index, root ->
            val replyState = replies[root.id]
            if (previous != null && previous.items.getOrNull(index) === root &&
                previous.replies[root.id] === replyState
            ) {
                for (row in previous.starts[index] until previous.starts[index + 1]) {
                    add(previous.rows[row])
                }
            } else {
                addConversation(root, replyState)
            }
            starts[index + 1] = size
        }
    }
}

/** 将对话拆成可独立惰性加载的行，同时保持根评论和回复的稳定身份。 */
internal fun paragraphReviewListEntries(
    state: ParagraphReviewUiState,
    conversations: List<ParagraphReviewListEntry> = ConversationRows(state.items, state.replies).rows,
): List<ParagraphReviewListEntry> = buildList {
    if (state.quote.isNotBlank()) add(ParagraphReviewListEntry.Quote(state.quote, state.quoteExpanded))
    addAll(conversations)
    add(ParagraphReviewListEntry.Footer(
        empty = state.items.isEmpty(), loading = state.loading, failed = state.error != null, hasMore = state.hasMore,
        page = state.page,
    ))
}

private fun MutableList<ParagraphReviewListEntry>.addConversation(
    root: ParagraphReviewItem,
    repliesState: ParagraphRepliesState?,
) {
    if (root.replies.isEmpty() && repliesState == null) {
        val hasToggle = root.replyCount > 0
        add(ParagraphReviewListEntry.Root(root, false, hasToggle,
            if (hasToggle) ParagraphReviewCardSegment.FIRST else ParagraphReviewCardSegment.SINGLE))
        if (hasToggle) add(ParagraphReviewListEntry.ReplyToggle(root.id, root.isGod, root.replyCount))
        return
    }
    val expanded = repliesState?.expanded == true
    // ID 重合时以内嵌预览中的对象为准，已收起的独立回复仍计入已知数量。
    val replyIds = HashSet<String>()
    val visibleReplies = ArrayList<ParagraphReviewItem>()
    root.replies.forEach { reply ->
        if (replyIds.add(reply.id)) visibleReplies.add(reply)
    }
    val inlineCount = visibleReplies.size
    repliesState?.items?.forEach { reply ->
        if (replyIds.add(reply.id) && expanded) visibleReplies.add(reply)
    }
    val hiddenCount = maxOf(root.replyCount, replyIds.size) - inlineCount
    val hasToggle = hiddenCount > 0 || expanded
    add(ParagraphReviewListEntry.Root(root, expanded, hasToggle,
        if (visibleReplies.isEmpty() && !hasToggle) ParagraphReviewCardSegment.SINGLE else ParagraphReviewCardSegment.FIRST))
    visibleReplies.forEachIndexed { index, reply ->
        val segment = if (!hasToggle && index == visibleReplies.lastIndex)
            ParagraphReviewCardSegment.LAST else ParagraphReviewCardSegment.MIDDLE
        add(ParagraphReviewListEntry.Reply(root.id, root.isGod, reply, expanded, hasToggle, segment))
    }
    if (!expanded && hiddenCount > 0) add(ParagraphReviewListEntry.ReplyToggle(root.id, root.isGod, hiddenCount))
    if (expanded) add(ParagraphReviewListEntry.ReplyFooter(root.id, root.isGod, checkNotNull(repliesState), visibleReplies.isEmpty()))
}
