package io.legado.app.web.mcp

/** 章节搜索只做字面匹配，避免正则回溯无法在章节预算内终止。
 * 不依赖 Android，偏移使用 UTF-16 下标，便于 JVM 回归验证。 */
internal class McpTextQuery private constructor(
    val text: String,
    private val ignoreCase: Boolean
) {

    companion object {
        const val MAX_QUERY_LENGTH = 200

        /** 单个片段的最大长度，包含省略标记。 */
        const val MAX_SNIPPET_CHARS = 600

        private const val MAX_COUNT_PER_CHAPTER = 100_000

        fun compile(text: String, ignoreCase: Boolean): McpTextQuery {
            val normalized = text.trim()
            require(normalized.isNotEmpty()) { "query must not be blank" }
            require(normalized.length <= MAX_QUERY_LENGTH) {
                "query is too long, max $MAX_QUERY_LENGTH chars"
            }
            return McpTextQuery(normalized, ignoreCase)
        }
    }

    fun count(content: String): Int {
        if (content.isEmpty()) return 0
        var count = 0
        var index = content.indexOf(text, 0, ignoreCase)
        while (index >= 0) {
            count++
            if (count >= MAX_COUNT_PER_CHAPTER) break
            index = content.indexOf(text, index + text.length, ignoreCase)
        }
        return count
    }

    fun snippets(content: String, limit: Int, contextChars: Int): List<String> {
        if (limit <= 0 || content.isEmpty()) return emptyList()
        val context = contextChars.coerceAtLeast(0)
        val result = ArrayList<String>(limit)
        var index = content.indexOf(text, 0, ignoreCase)
        while (index >= 0 && result.size < limit) {
            result.add(buildSnippet(content, index, text.length, context))
            index = content.indexOf(text, index + text.length, ignoreCase)
        }
        return result
    }

    private fun buildSnippet(
        content: String,
        matchStart: Int,
        matchLength: Int,
        contextChars: Int
    ): String {
        val matchEnd = matchStart + matchLength
        var start = (matchStart - contextChars).coerceAtLeast(0)
        var end = (matchEnd + contextChars).coerceAtMost(content.length)
        val contentBudget = MAX_SNIPPET_CHARS - 2 // 为两侧省略标记预留空间
        if (end - start > contentBudget) {
            // 优先保留完整命中，再把剩余预算分配给两侧上下文。
            val hitBudget = minOf(matchLength, contentBudget)
            val contextBudget = (contentBudget - hitBudget) / 2
            start = (matchStart - contextBudget).coerceAtLeast(0)
            end = (matchEnd + contextBudget).coerceAtMost(content.length)
            if (end - start > contentBudget) {
                end = (start + contentBudget).coerceAtMost(content.length)
            }
        }
        if (start >= end) return ""
        val prefix = if (start > 0) "…" else ""
        val suffix = if (end < content.length) "…" else ""
        return prefix + content.substring(start, end) + suffix
    }
}
