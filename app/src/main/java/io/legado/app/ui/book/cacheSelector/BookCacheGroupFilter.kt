package io.legado.app.ui.book.cacheSelector

import io.legado.app.constant.BookType
import io.legado.app.data.entities.BookGroup

/** 与 BookDao.flowByGroup 的分组条件一致；掩码必须来自全部已定义用户组。 */
internal fun matchesBookCacheGroup(
    bookGroup: Long,
    bookType: Int,
    groupId: Long?,
    userGroupMask: Long,
): Boolean = when (groupId) {
    null, BookGroup.IdAll -> true
    BookGroup.IdLocal -> bookType and BookType.local > 0
    BookGroup.IdAudio -> bookType and BookType.audio > 0
    BookGroup.IdVideo -> bookType and BookType.video > 0
    BookGroup.IdError -> bookType and BookType.updateError > 0
    BookGroup.IdNetNone -> bookType and (BookType.audio or BookType.video or BookType.local) == 0 &&
        bookGroup and userGroupMask == 0L
    // DAO 的本地未分组也包含本地音频/视频，不沿用标签页的媒体排除条件。
    BookGroup.IdLocalNone -> bookType and BookType.local > 0 &&
        bookGroup and userGroupMask == 0L
    else -> groupId > 0 && bookGroup and groupId > 0
}

/** 保留缓存选择页按书名、作者忽略大小写搜索的行为。 */
internal fun matchesBookCacheSearch(name: String, author: String, searchKey: String): Boolean =
    searchKey.isBlank() || name.contains(searchKey, ignoreCase = true) ||
        author.contains(searchKey, ignoreCase = true)
