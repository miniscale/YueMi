package io.legado.app.data.entities

/** MCP 列表和统计只传输元信息，避免把所有书源的主脚本加载进内存。 */
data class McpBookSourceSummary(
    val bookSourceUrl: String,
    val bookSourceName: String,
    val bookSourceGroup: String?,
    val bookSourceComment: String?,
    val bookSourceType: Int,
    val enabled: Boolean,
    val enabledExplore: Boolean,
    val eventListener: Boolean,
    val hasMainJs: Boolean,
    val hasJsLib: Boolean,
    val hasSearchUrl: Boolean,
    val hasExploreUrl: Boolean,
    val hasLoginUrl: Boolean
)
