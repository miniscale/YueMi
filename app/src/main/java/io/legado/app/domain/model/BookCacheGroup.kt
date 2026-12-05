package io.legado.app.domain.model

/** 缓存选择页使用的书架分组，保留书架名称与排序。 */
data class BookCacheGroup(
    val groupId: Long,
    val groupName: String,
)
