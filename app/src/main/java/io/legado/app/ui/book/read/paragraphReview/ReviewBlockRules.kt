package io.legado.app.ui.book.read.paragraphReview

import io.legado.app.domain.model.ParagraphReviewItem

/** 匿名和缺失标识可能被多人共用，不允许按这些标识屏蔽用户。 */
internal fun reviewBlockUserId(value: String): String? = value.trim().takeUnless {
    it.isEmpty() || it.all { char -> char == '0' } || it.equals("null", true) ||
        it.equals("unknown", true) || it.equals("undefined", true)
}

internal fun reviewBlockKeywords(values: Iterable<String>): Set<String> = values.map { it.trim() }
    .filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.toCollection(linkedSetOf())

internal data class ReviewBlockProjection(
    val visible: ParagraphReviewUiState,
    val hiddenRoots: Boolean = false,
    val manualReplies: Set<String> = emptySet(),
) {
    /** 后台筛选可能晚于切段或切分类。等待同一页面的结果时清空旧图文并阻止预取。 */
    fun forCurrentPage(current: ParagraphReviewUiState): ReviewBlockProjection {
        if (current.error == ParagraphReviewError.CONTEXT_INVALID) return ReviewBlockProjection(current)
        if (visible.dataEpoch == current.dataEpoch && visible.filter == current.filter) return this
        return ReviewBlockProjection(ParagraphReviewUiState(
            dataEpoch = current.dataEpoch, filter = current.filter, loading = true,
            supportsLegacyFallback = current.supportsLegacyFallback,
        ))
    }
}

/** 屏蔽只作用于呈现层，原始游标、已加载对象和分类计数供翻页与撤销时继续使用。 */
internal data class ReviewBlockRules(
    val keywords: Set<String> = emptySet(),
    val users: Map<String, String> = emptyMap(),
) {
    /** 只暂停命中过屏蔽的列表自动翻页，避免连续空页一直请求到末页。 */
    fun project(state: ParagraphReviewUiState): ReviewBlockProjection {
        val visible = applyTo(state)
        if (visible === state) return ReviewBlockProjection(state)
        val affected = visible.replies.keys.filterTo(mutableSetOf()) { rootId ->
            visible.replies.getValue(rootId).items.size < state.replies.getValue(rootId).items.size
        }
        return ReviewBlockProjection(visible, visible.items.size < state.items.size, affected)
    }

    fun blocks(item: ParagraphReviewItem): Boolean =
        (users.isNotEmpty() && reviewBlockUserId(item.userId)?.let(users::containsKey) == true) ||
            keywords.any { it.isNotBlank() && item.content.contains(it, ignoreCase = true) }

    /** 内联和独立加载的回复有重叠，按 ID 只扣除一次。留有后续页时保留翻页入口。 */
    fun applyTo(state: ParagraphReviewUiState): ParagraphReviewUiState {
        if (keywords.isEmpty() && users.isEmpty()) return state
        val replies = state.replies.toMutableMap()
        val items = state.items.mapNotNull { root ->
            if (blocks(root)) {
                replies.remove(root.id)
                return@mapNotNull null
            }
            val loaded = replies[root.id]
            if (root.replies.isEmpty() && loaded == null) return@mapNotNull root
            val hidden = hashSetOf<String>()
            for (reply in root.replies) if (blocks(reply)) hidden.add(reply.id)
            for (reply in loaded?.items.orEmpty()) if (blocks(reply)) hidden.add(reply.id)
            if (hidden.isEmpty()) return@mapNotNull root
            val inline = root.replies.filterNot { it.id in hidden }
            var count = (root.replyCount - hidden.size).coerceAtLeast(0)
            if (loaded != null) {
                val remaining = loaded.items.filterNot { it.id in hidden }
                val more = loaded.hasMore || loaded.loading || loaded.error != null
                if (more) count = maxOf(count, inline.size + 1)
                if (!more && remaining.isEmpty() && inline.isEmpty()) {
                    count = 0
                    replies.remove(root.id)
                } else replies[root.id] = loaded.copy(items = remaining)
            }
            root.copy(replies = inline, replyCount = count)
        }
        return state.copy(items = items, replies = replies)
    }
}
