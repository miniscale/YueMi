package io.legado.app.domain.usecase

import io.legado.app.domain.gateway.BookDeletionGateway
import org.junit.Assert.*
import org.junit.Test

class DeleteBookUseCaseTest {
    @Test fun batchClearsOnlyMatchingSessionOnce() {
        val events = mutableListOf<String>()
        val useCase = DeleteBookUseCase(BookDeletionGateway { fail() }, { "b" }, { events.add("clear") })
        useCase.executeBatch(listOf("a", "c")) { events.add("ac") }
        useCase.executeBatch(listOf("a", "b")) { events.add("ab") }
        assertEquals(listOf("ac", "clear", "ab"), events)
    }

    @Test fun `matching reader is cleared before record deletion`() {
        val events = mutableListOf<String>()
        val bookUrl = "file:///books/原文 book.epub?key=a%2Fb"
        var readingUrl: String? = bookUrl
        val useCase = DeleteBookUseCase(
            gateway = BookDeletionGateway { deletedUrl ->
                assertEquals(bookUrl, deletedUrl)
                assertNull(readingUrl)
                events += "delete"
            },
            currentReadingBookUrl = { readingUrl },
            clearReadingBook = { readingUrl = null; events += "clear" },
        )
        useCase.execute(bookUrl)
        assertEquals(listOf("clear", "delete"), events)
    }

    @Test fun `another reader is retained`() {
        var cleared = false
        var deletedUrl: String? = null
        DeleteBookUseCase(
            BookDeletionGateway { deletedUrl = it },
            { "other" },
            { cleared = true },
        ).execute("old")
        assertFalse(cleared)
        assertEquals("old", deletedUrl)
    }

    @Test fun `absent reader still deletes the record`() {
        var deletedUrl: String? = null
        DeleteBookUseCase(
            BookDeletionGateway { deletedUrl = it },
            { null },
            { fail("不应清空不存在的阅读会话") },
        ).execute("old")
        assertEquals("old", deletedUrl)
    }

    @Test fun `DAO failure propagates after clearing and prevents subsequent cleanup`() {
        val failure = IllegalStateException("delete failed")
        val events = mutableListOf<String>()
        var readingUrl: String? = "old"
        var cleanup = false
        val useCase = DeleteBookUseCase(
            BookDeletionGateway { deletedUrl ->
                assertEquals("old", deletedUrl)
                assertNull(readingUrl)
                events += "delete"
                throw failure
            },
            { readingUrl },
            { readingUrl = null; events += "clear" },
        )
        try {
            useCase.execute("old")
            cleanup = true
            fail("删除异常必须传播")
        } catch (actual: IllegalStateException) {
            assertSame(failure, actual)
        }
        assertNull(readingUrl)
        assertEquals(listOf("clear", "delete"), events)
        assertFalse(cleanup)
    }

    @Test fun `reader cleanup failure prevents record deletion`() {
        val failure = IllegalStateException("clear failed")
        var deleted = false
        try {
            DeleteBookUseCase(
                BookDeletionGateway { deleted = true },
                { "old" },
                { throw failure },
            ).execute("old")
            fail("清理异常必须传播")
        } catch (actual: IllegalStateException) {
            assertSame(failure, actual)
        }
        assertFalse(deleted)
    }
}
