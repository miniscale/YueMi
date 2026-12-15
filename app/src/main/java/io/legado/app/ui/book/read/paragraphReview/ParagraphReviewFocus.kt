package io.legado.app.ui.book.read.paragraphReview

/** 仅筛选当前分类已加载的主评，不改变书源分页游标、回复归属或分类总数。 */
internal enum class ReviewFocus {
    ALL, GOD, AUTHOR, POPULAR;

    fun applyTo(state: ParagraphReviewUiState): ParagraphReviewUiState {
        if (this == ALL) return state
        return state.copy(items = state.items.filter {
            when (this) {
                GOD -> it.isGod
                AUTHOR -> it.authorLiked
                POPULAR -> it.likes >= 10
                ALL -> true
            }
        })
    }
}

/** 收起全部回复时只校正当前可见的展开会话，其他行由列表的稳定键保位。 */
internal fun ParagraphReviewListEntry.expandedRootId(): String? = when (this) {
    is ParagraphReviewListEntry.Root -> item.id.takeIf { expanded }
    is ParagraphReviewListEntry.Reply -> rootId.takeIf { expanded }
    is ParagraphReviewListEntry.ReplyFooter -> rootId
    else -> null
}

/** 根据收起后的行序号定位主评。仅在主动收起全部时计算，避免在滚动期间重复投影。 */
internal fun ParagraphReviewUiState.collapsedAnchor(firstVisible: Int): Int? {
    val rootId = paragraphReviewListEntries(this).getOrNull(firstVisible)?.expandedRootId() ?: return null
    val collapsed = copy(replies = replies.mapValues { (_, reply) -> reply.copy(expanded = false) })
    return paragraphReviewListEntries(collapsed).indexOfFirst {
        it is ParagraphReviewListEntry.Root && it.item.id == rootId
    }.takeIf { it >= 0 }
}
