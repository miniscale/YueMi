package io.legado.app.data.repository

import io.legado.app.data.dao.BookmarkDao
import io.legado.app.data.entities.Bookmark
import io.legado.app.domain.gateway.BookmarkExportGateway
import io.legado.app.utils.GSON
import io.legado.app.utils.writeToOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.OutputStream

/** 读取书签并导出，数据库实体和格式转换均留在数据层。 */
class BookmarkExportRepository(
    private val bookmarkDao: BookmarkDao,
) : BookmarkExportGateway {

    override suspend fun exportJson(outputStream: OutputStream) = withContext(Dispatchers.IO) {
        GSON.writeToOutputStream(outputStream, bookmarkDao.all)
    }

    override suspend fun exportMarkdown(outputStream: OutputStream) = withContext(Dispatchers.IO) {
        outputStream.writeBookmarksMarkdown(bookmarkDao.all)
    }
}

/** 按 DAO 的书名、作者排序结果流式写入；书名或作者变化时开始新的分组。 */
internal fun OutputStream.writeBookmarksMarkdown(bookmarks: List<Bookmark>) {
    var previousBook: Pair<String, String>? = null
    bookmarks.forEach { bookmark ->
        val book = bookmark.bookName to bookmark.bookAuthor
        if (book != previousBook) {
            previousBook = book
            write("## ${bookmark.bookName} ${bookmark.bookAuthor}\n\n".toByteArray())
        }
        write("#### ${bookmark.chapterName}\n\n".toByteArray())
        write("###### 原文\n ${bookmark.bookText}\n\n".toByteArray())
        write("###### 摘要\n ${bookmark.content}\n\n".toByteArray())
    }
}
