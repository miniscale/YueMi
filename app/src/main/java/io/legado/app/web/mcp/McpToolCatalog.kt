package io.legado.app.web.mcp

import androidx.annotation.StringRes
import io.legado.app.R

/** 可由用户在管理页独立关闭的 MCP 工具模块；HTTP 工具共享认证信任边界。 */
data class McpToolModule(
    val id: String,
    @StringRes val titleRes: Int,
    val toolNames: Set<String>
)

/** 工具归属的唯一目录，同时供服务端过滤和管理页展示使用。
 * 每个工具必须且只能属于一个模块，一致性测试防止遗漏或重复。 */
object McpToolCatalog {

    const val GENERAL = "general"
    const val BOOK_SOURCE = "book_source"
    const val EXPLORE = "explore"
    const val RSS = "rss"
    const val BOOKSHELF = "bookshelf"
    const val SETTINGS = "settings"
    const val DEVELOPER = "developer"

    val modules: List<McpToolModule> = listOf(
        McpToolModule(
            id = GENERAL,
            titleRes = R.string.mcp_module_general,
            toolNames = setOf("legado_ping", "legado_get_api_summary")
        ),
        McpToolModule(
            id = BOOK_SOURCE,
            titleRes = R.string.mcp_module_book_source,
            toolNames = setOf(
                "book_source_list",
                "book_source_stats_get",
                "book_source_get",
                "book_source_explore_kinds_get",
                "book_source_save",
                "book_source_delete",
                "book_source_set_enabled",
                "book_source_debug",
                "book_search"
            )
        ),
        McpToolModule(
            id = EXPLORE,
            titleRes = R.string.mcp_module_explore,
            toolNames = setOf(
                "explore_source_list",
                "explore_source_set_enabled",
                "explore_books",
                "explore_book_info"
            )
        ),
        McpToolModule(
            id = RSS,
            titleRes = R.string.mcp_module_rss,
            toolNames = setOf(
                "rss_source_list",
                "rss_source_stats_get",
                "rss_source_get",
                "rss_source_save",
                "rss_source_import",
                "rss_source_export",
                "rss_source_delete",
                "rss_source_set_enabled",
                "rss_source_categories",
                "rss_source_debug",
                "rss_articles_fetch",
                "rss_article_list",
                "rss_article_get",
                "rss_article_content_get",
                "rss_star_list",
                "rss_star_get",
                "rss_star_save",
                "rss_star_delete",
                "rss_read_record_list",
                "rss_read_record_get",
                "rss_read_record_save",
                "rss_read_record_delete",
                "rss_rule_subscription_list",
                "rss_rule_subscription_get",
                "rss_rule_subscription_save",
                "rss_rule_subscription_delete",
                "rss_rule_subscription_refresh"
            )
        ),
        McpToolModule(
            id = BOOKSHELF,
            titleRes = R.string.mcp_module_bookshelf,
            // 标签工具并入书架模块：标签本来就是书架的子能力，独立模块只是多余的开关层级
            toolNames = setOf(
                "bookshelf_stats_get",
                "bookshelf_book_list",
                "bookshelf_book_get",
                "bookshelf_current_book_get",
                "bookshelf_book_upsert",
                "bookshelf_book_delete",
                "bookshelf_group_list",
                "bookshelf_group_get",
                "bookshelf_group_upsert",
                "bookshelf_group_delete",
                "bookshelf_book_group_update",
                "bookshelf_chapter_list",
                "bookshelf_chapter_content_get",
                "bookshelf_text_window_get",
                "bookshelf_chapter_snippets_get",
                "bookshelf_text_search",
                "bookshelf_cache_status_get",
                "bookshelf_cache_download",
                "bookshelf_cache_clear",
                "bookshelf_bookmark_list",
                "bookshelf_bookmark_get",
                "bookshelf_bookmark_upsert",
                "bookshelf_bookmark_delete",
                "bookshelf_read_record_list",
                "bookshelf_read_record_get",
                "bookshelf_read_record_upsert",
                "bookshelf_read_record_delete",
                "bookshelf_search",
                "bookshelf_book_sources_get",
                "bookshelf_change_source_preview",
                "bookshelf_replace_rule_list",
                "bookshelf_replace_rule_get",
                "bookshelf_replace_rule_upsert",
                "bookshelf_replace_rule_delete",
                "bookshelf_replace_rule_set_enabled",
                "bookshelf_replace_rule_draft_upsert",
                "bookshelf_replace_rule_draft_apply",
                "bookshelf_replace_rule_rollback",
                // ---- 标签（并入书架，不再单列模块） ----
                "bookshelf_tag_list",
                "bookshelf_tag_stats_get",
                "bookshelf_tag_get",
                "bookshelf_book_tags_get",
                "bookshelf_smart_tag_list",
                "bookshelf_book_tags_update",
                "bookshelf_tag_assign",
                "bookshelf_tag_create",
                "bookshelf_tag_rename",
                "bookshelf_tag_delete",
                "bookshelf_tag_visibility_set",
                "bookshelf_tag_reorder",
                "bookshelf_smart_tag_set_enabled"
            )
        ),
        McpToolModule(
            id = SETTINGS,
            titleRes = R.string.mcp_module_settings,
            toolNames = setOf(
                "settings_rule_stats_get",
                "settings_txt_toc_rule_list",
                "settings_txt_toc_rule_get",
                "settings_txt_toc_rule_upsert",
                "settings_txt_toc_rule_delete",
                "settings_txt_toc_rule_set_enabled",
                "settings_replace_rule_list",
                "settings_replace_rule_get",
                "settings_replace_rule_upsert",
                "settings_replace_rule_delete",
                "settings_replace_rule_set_enabled",
                "settings_dict_rule_list",
                "settings_dict_rule_get",
                "settings_dict_rule_upsert",
                "settings_dict_rule_delete",
                "settings_dict_rule_set_enabled"
            )
        ),
        McpToolModule(
            id = DEVELOPER,
            titleRes = R.string.mcp_module_developer,
            toolNames = setOf(
                "network_log_list",
                "network_log_get",
                "network_log_clear",
                "debug_log_list",
                "debug_log_get",
                "debug_log_clear"
            )
        )
    )

    /** 索引在模块列表之后构造，保留目录顺序。 */
    val allToolNames: Set<String> = modules.flatMapTo(linkedSetOf()) { it.toolNames }

    private val moduleByToolName: Map<String, McpToolModule> =
        linkedMapOf<String, McpToolModule>().apply {
            modules.forEach { module ->
                module.toolNames.forEach { toolName ->
                    // 保留首次归属，重复注册由目录一致性测试拒绝。
                    if (!containsKey(toolName)) put(toolName, module)
                }
            }
        }

    fun moduleOf(toolName: String): McpToolModule? = moduleByToolName[toolName]

    fun enabledModules(disabledIds: Set<String>): List<McpToolModule> =
        modules.filter { it.id !in disabledIds }
}
