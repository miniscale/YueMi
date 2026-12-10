package io.legado.app.domain.usecase

import io.legado.app.domain.gateway.BookDeletionGateway

/** 删除书籍时先清理匹配的阅读会话，再删除持久化记录。 */
class DeleteBookUseCase(
    private val gateway: BookDeletionGateway,
    private val currentReadingBookUrl: () -> String?,
    private val clearReadingBook: () -> Unit,
) {
    fun execute(bookUrl: String) {
        if (currentReadingBookUrl() == bookUrl) {
            clearReadingBook()
        }
        gateway.delete(bookUrl)
    }
}
