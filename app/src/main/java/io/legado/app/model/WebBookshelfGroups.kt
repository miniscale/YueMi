package io.legado.app.model

import androidx.annotation.Keep
import io.legado.app.constant.BookType

/**
 * 将手机书架的分组快照转换为 Web 可见分组，不依赖 Room 或 Android 运行时。
 *
 * 可见性与 BookGroupDao.show、书籍范围与手机书架标签筛选保持一致。
 */
internal object WebBookshelfGroups {

    data class Group(
        val groupId: Long,
        val groupName: String,
        val order: Int,
        val show: Boolean,
    )

    data class Book(
        val bookUrl: String,
        val type: Int,
        val group: Long,
    )

    @Keep
    data class VisibleGroup(
        val groupId: String,
        val groupName: String,
        val order: Int,
        val bookUrls: List<String>,
    )

    /**
     * [groups] 必须包含隐藏分组，否则其书籍会被误归入未分组。
     * 标签可见性按 BookGroupDao.show 检查全部记录；成员按 BookDao.flowShelfByGroup 排除临时阅读书籍。
     * 本地未分组标签需有非媒体书籍才可见，但成员仍包含同组本地音视频，与手机列表一致。
     */
    fun select(groups: List<Group>, books: List<Book>): List<VisibleGroup> {
        val userGroupMask = groups.filter { it.groupId > 0 }
            .fold(0L) { mask, group -> mask or group.groupId }
        val shelfBooks = books.filter { it.type and BookType.notShelf == 0 }
        return groups.filter { group ->
            group.show && (group.groupId == -1L || books.any {
                matchesVisibility(it, group.groupId, userGroupMask)
            })
        }.sortedBy { it.order }.map { group ->
            val urls = shelfBooks.filter { matches(it, group.groupId, userGroupMask) }
                .map { it.bookUrl }
            VisibleGroup(group.groupId.toString(), group.groupName, group.order, urls)
        }
    }

    private fun matches(book: Book, groupId: Long, userGroupMask: Long): Boolean = when (groupId) {
        -1L -> true
        -2L -> book.type and BookType.local > 0
        -3L -> book.type and BookType.audio > 0
        -6L -> book.type and BookType.video > 0
        -11L -> book.type and BookType.updateError > 0
        -4L -> book.type and (BookType.audio or BookType.video or BookType.local) == 0 &&
            book.group and userGroupMask == 0L
        -5L -> book.type and BookType.local > 0 && book.group and userGroupMask == 0L
        else -> groupId > 0 && book.group and groupId > 0
    }

    private fun matchesVisibility(book: Book, groupId: Long, userGroupMask: Long): Boolean =
        matches(book, groupId, userGroupMask) &&
            (groupId != -5L || book.type and (BookType.audio or BookType.video) == 0)
}
