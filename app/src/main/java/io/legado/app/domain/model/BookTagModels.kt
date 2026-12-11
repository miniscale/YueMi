package io.legado.app.domain.model

/** 一条"分组内标签"的读视图，字段与 MCP `bookshelf_tag_list` 的条目一一对应。 */
data class BookTagEntry(
    val tag: String,
    val groupId: Long,
    val groupName: String,
    val order: Int,
    val visible: Boolean,
    val assignedCount: Int,
    /** custom | smart | both，与 MCP 文档口径一致 */
    val source: String,
)

data class BookTagGroupView(
    val groupId: Long,
    val groupName: String,
    val tags: List<BookTagEntry>,
)

data class BookTagGroupStat(
    val groupId: Long,
    val groupName: String,
    val tagCount: Int,
    val taggedBookCount: Int,
)

data class BookTagStats(
    val tagCount: Int,
    val groupCount: Int,
    val taggedBookCount: Int,
    val untaggedBookCount: Int,
    val groups: List<BookTagGroupStat>,
    val smartTagsEnabled: Boolean,
    val tagBarEnabled: Boolean,
    /** 配置里存在、但分组已删除的 groupId（读工具不写回，只报告） */
    val orphanGroups: List<Long>,
)

data class TagBookHit(
    val bookUrl: String,
    val name: String,
    val author: String,
    /** custom | smart */
    val via: String,
)

data class BookTagDetail(
    val tag: String,
    val groupId: Long,
    val groupName: String,
    val visible: Boolean,
    val order: Int,
    val books: List<TagBookHit>,
)

data class SmartTagRef(val id: String, val name: String)

data class BookTagsView(
    val bookUrl: String,
    val customTagRaw: String?,
    val customTags: List<String>,
    val smartTags: List<SmartTagRef>,
    val allTags: List<String>,
)

data class BookTagUpdateResult(
    val before: List<String>,
    val after: List<String>,
    val changed: Boolean,
)

data class TagAssignResult(
    val tag: String,
    val updated: Int,
    val skipped: Int,
)

data class TagRenameResult(
    val oldTag: String,
    val newTag: String,
    val booksUpdated: Int,
    val groupsUpdated: Int,
)

data class TagDeleteResult(
    val tag: String,
    val groupId: Long,
    val booksUpdated: Int,
    val groupsUpdated: Int,
)

data class SmartTagInfo(
    val id: String,
    val name: String,
    val description: String,
    val enabled: Boolean,
    val assignedCount: Int,
)

data class SmartTagState(
    val enabled: Boolean,
    val tags: List<SmartTagInfo>,
)

/** 标签管理使用的书籍投影，避免界面依赖 Room 类型。 */
data class BookTagBook(
    val bookUrl: String, val name: String, val author: String, val customTag: String?,
)

data class BookTagManagementGroup(
    val groupId: Long, val groupName: String, val books: List<BookTagBook>, val tags: List<BookTagEntry>,
)

data class BookTagManagementView(
    val groups: List<BookTagManagementGroup>, val smartTags: SmartTagState,
)
