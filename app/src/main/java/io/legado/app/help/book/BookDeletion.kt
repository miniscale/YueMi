package io.legado.app.help.book

import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.repository.BookDeletionRepository
import io.legado.app.domain.usecase.DeleteBookUseCase
import io.legado.app.model.ReadBook

/** 组装删除用例；缓存清理由各入口保留，以免换源误删已迁移缓存。 */
object BookDeletion {
    fun execute(book: Book) {
        DeleteBookUseCase(
            BookDeletionRepository(appDb.bookDao),
            { ReadBook.book?.bookUrl },
            { ReadBook.book = null },
        ).execute(book.bookUrl)
    }
}
