package io.legado.app.data.repository

import io.legado.app.data.dao.BookDao
import io.legado.app.data.entities.Book
import io.legado.app.domain.gateway.BookDeletionGateway

/** 仅负责删除书籍记录，缓存及阅读会话由用例和调用方管理。 */
class BookDeletionRepository(private val bookDao: BookDao) : BookDeletionGateway {
    override fun delete(bookUrl: String) {
        bookDao.delete(Book(bookUrl = bookUrl))
    }
}
