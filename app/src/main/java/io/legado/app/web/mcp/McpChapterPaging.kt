package io.legado.app.web.mcp

/** 章节范围分页使用独立的逻辑结束位置；单页截断后仍返回下一页游标。 */
internal data class McpChapterPage(
    val indexes: List<Int>,
    /** 逻辑查询范围的结束位置（不包含该位置）。 */
    val rangeEnd: Int,
    val hasMore: Boolean,
    val nextStart: Int?,
    /** 查询范围内本页尚未返回的章节数量。 */
    val remaining: Int
)

internal object McpChapterPaging {

    fun page(
        allIndexes: List<Int>,
        start: Int,
        end: Int?,
        limit: Int
    ): McpChapterPage {
        require(limit > 0) { "limit must be positive" }
        val rangeStart = start.coerceAtLeast(0)
        val bookEnd = allIndexes.lastOrNull()?.plus(1) ?: 0
        val rangeEnd = (end ?: bookEnd).coerceIn(rangeStart, maxOf(rangeStart, bookEnd))
        if (rangeEnd <= rangeStart) {
            return McpChapterPage(
                indexes = emptyList(),
                rangeEnd = rangeEnd,
                hasMore = false,
                nextStart = null,
                remaining = 0
            )
        }
        val candidates = allIndexes.filter { it >= rangeStart && it < rangeEnd }
        val returned = candidates.take(limit)
        val hasMore = candidates.size > returned.size
        return McpChapterPage(
            indexes = returned,
            rangeEnd = rangeEnd,
            hasMore = hasMore,
            nextStart = if (hasMore) returned.lastOrNull()?.plus(1) else null,
            remaining = candidates.size - returned.size
        )
    }
}
