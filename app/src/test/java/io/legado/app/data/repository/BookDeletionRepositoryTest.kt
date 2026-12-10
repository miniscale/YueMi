package io.legado.app.data.repository

import io.legado.app.data.dao.BookDao
import io.legado.app.data.entities.Book
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertSame
import org.junit.Assert.fail
import org.junit.Test

class BookDeletionRepositoryTest {
    @Test fun `deletion delegates the requested URL to the injected DAO`() {
        val dao = mockk<BookDao>(relaxed = true)
        val bookUrl = "file:///books/原文 book.epub?key=a%2Fb"
        BookDeletionRepository(dao).delete(bookUrl)
        verify(exactly = 1) { dao.delete(Book(bookUrl = bookUrl)) }
    }

    @Test fun `DAO failure is not swallowed`() {
        val dao = mockk<BookDao>()
        val bookUrl = "old"
        val failure = IllegalStateException("DAO failed")
        every { dao.delete(Book(bookUrl = bookUrl)) } throws failure
        try {
            BookDeletionRepository(dao).delete(bookUrl)
            fail("删除失败必须传播")
        } catch (actual: IllegalStateException) {
            assertSame(failure, actual)
        }
    }
}
