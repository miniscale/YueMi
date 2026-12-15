package io.legado.app.help.book

import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.repository.BookDeletionRepository
import io.legado.app.domain.usecase.DeleteBookUseCase
import io.legado.app.model.ReadBook

/** 组装删除用例；缓存清理由各入口保留，以免换源误删已迁移缓存。 */
object BookDeletion {
    private fun useCase() = DeleteBookUseCase(
        BookDeletionRepository(appDb.bookDao),
        { ReadBook.book?.bookUrl },
        { ReadBook.book = null },
    )

    fun execute(book: Book) = useCase().execute(book.bookUrl)

    fun executeBatch(books: List<Book>) {
        useCase().executeBatch(books.map { it.bookUrl }) {
            appDb.bookDao.delete(*books.toTypedArray())
        }
    }
}
