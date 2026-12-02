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

    // Keep cursor changes observable even if a filtered page contributes no rows.
    data class Footer(val empty: Boolean, val loading: Boolean, val failed: Boolean, val hasMore: Boolean, val page: Int) : ParagraphReviewListEntry {
        // A placeholder must not remain the visible anchor when the first page is inserted before it.
        override val key = if (empty) "initial-footer" else "footer"
        override val contentType = "footer"
    }
}

/** Retains conversation projections across quote and pagination metadata changes. */
internal class ParagraphReviewListProjector {
    private var items: List<ParagraphReviewItem>? = null
    private var replies: Map<String, ParagraphRepliesState>? = null
    private var conversations: List<ParagraphReviewListEntry> = emptyList()

    fun project(state: ParagraphReviewUiState): List<ParagraphReviewListEntry> {
        // UiState publishes new collection snapshots for data changes; metadata does not affect rows.
        if (items !== state.items || replies !== state.replies) {
            conversations = paragraphReviewConversationEntries(state.items, state.replies)
            items = state.items
            replies = state.replies
        }
        return paragraphReviewListEntries(state, conversations)
    }
}

/** Flattens each conversation into independently lazy rows while retaining stable root/reply identity. */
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
        // One id set serves preview deduplication, the known count and the expanded union.
        // Inline values win on overlap, matching the source's preview-first presentation.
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
