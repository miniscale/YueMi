package io.legado.app.data.repository

import io.legado.app.constant.AppLog
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.dao.BookDao
import io.legado.app.data.entities.Book
import io.legado.app.domain.model.ReadRecordBookKey
import io.legado.app.help.config.AppConfig
import io.legado.app.model.BookCover
import io.legado.app.utils.getPrefString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import splitties.init.appCtx

class BookRepository(private val bookDao: BookDao = appDb.bookDao) : io.legado.app.domain.gateway.ReadRecordMetadataGateway {
    private val metadata = ReadRecordMetadataLoader(
        readBooks = { keys ->
            val requested = keys.toSet()
            keys.map { it.name }.distinct().chunked(500).flatMap { names ->
                bookDao.findByName(*names.toTypedArray())
            }.filter { ReadRecordBookKey(it.name, it.author) in requested }
                .associateBy { ReadRecordBookKey(it.name, it.author) }
        },
        resolveCover = { book -> resolveBookCover(book) },
    )

    /** 先批量读取本页书籍，供章节与封面共用；50 个不同书名只需一次查询。 */
    override suspend fun prepareReadRecordMetadata(keys: List<ReadRecordBookKey>) = withContext(Dispatchers.IO) {
        metadata.prepare(keys)
    }

    override fun invalidateReadRecordMetadata() = metadata.invalidate()

    override suspend fun getChapterTitle(bookName: String, bookAuthor: String, chapterIndex: Int): String? = withContext(Dispatchers.IO) {
        val book = bookDao.getBook(bookName, bookAuthor) ?: return@withContext null
        appDb.bookChapterDao.getChapter(book.bookUrl, chapterIndex)?.title
    }

    override suspend fun getBookCoverByNameAndAuthor(bookName: String, bookAuthor: String): String? = withContext(Dispatchers.IO) {
        metadata.getCover(ReadRecordBookKey(bookName, bookAuthor))
    }

    private suspend fun resolveBookCover(book: Book?): String? {
        if (book == null) return getConfiguredDefaultCover()
        BookCover.getGalleryDefaultCover(book.bookUrl, book.getDisplayCover())?.let { return it }
        book.getDisplayCover()?.takeIf { it.isNotBlank() }?.let { return it }
        val coverUrl = try {
            BookCover.searchCover(book)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            AppLog.put("AppTag.BookRepository: 搜索封面失败 ${book.bookUrl}", error)
            null
        }
        if (coverUrl.isNullOrBlank()) return getConfiguredDefaultCover()
        // 只补空封面，不用过时的整本实体覆盖并发更新的阅读进度或用户封面。
        bookDao.fillMissingReadRecordCover(book.bookUrl, coverUrl)
        return coverUrl
    }

    override suspend fun getBookDurChapterTitle(bookName: String, bookAuthor: String): String? = withContext(Dispatchers.IO) {
        metadata.getChapterTitle(ReadRecordBookKey(bookName, bookAuthor))
    }

    override suspend fun getAuthorByBookName(bookName: String): String? = withContext(Dispatchers.IO) {
        bookDao.getBookByName(bookName)?.author?.ifBlank { null }
    }

    override fun getConfiguredDefaultCover(): String? {
        CoverGalleryRepository().getDefaultCoverPath()?.let { return it }
        val preferenceKey = if (AppConfig.isNightTheme) PreferKey.defaultCoverDark else PreferKey.defaultCover
        return appCtx.getPrefString(preferenceKey)?.takeIf { it.isNotBlank() }
    }
}
