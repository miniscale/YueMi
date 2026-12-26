package io.legado.app.model

import io.legado.app.constant.ReadConstants
import io.legado.app.data.entities.Book
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderTocRefreshTest {
    private val book = Book(bookUrl = "old", origin = "source", lastCheckTime = 0,
        readConfig = Book.ReadConfig(reverseToc = false)).apply { tocHtml = "html" }
    private val guard = ReadingProgressGuard().apply { onBookChanged(book) }
    private val refresh = ReaderTocRefresh(guard)
    private val now = ReadConstants.TOC_UPDATE_MIN_INTERVAL_MS

    @Test
    fun parsingAndThrottlingDoNotDirtyLiveOrPreviousBook() {
        val request = requireNotNull(refresh.begin(book, now))
        assertEquals("html", request.parsed.tocHtml)
        request.parsed.bookUrl = "new"
        request.parsed.lastCheckTime = now + 1
        request.parsed.config.reverseToc = true
        for (original in listOf(book, request.previous)) {
            assertEquals("old", original.bookUrl)
            assertEquals(0L, original.lastCheckTime)
            assertFalse(original.config.reverseToc)
        }
        book.durChapterPos = 42
        assertTrue(request.isCurrent(book))
        assertNull(refresh.begin(book, now + 1))
        assertTrue(refresh.begin(book, now * 2) != null)
    }

    @Test
    fun switchOrReopenSuppressesOldResultEvenAtTheSameUrl() {
        val request = requireNotNull(refresh.begin(book, now))
        assertFalse(request.isCurrent(null))
        assertFalse(request.isCurrent(book.copy()))
        guard.onBookChanged(book.copy(bookUrl = "another"))
        guard.onBookChanged(book)
        assertFalse(request.isCurrent(book))
        assertTrue(refresh.begin(book, now + 1) != null)
    }

    @Test
    fun savedCheckTimeAndInPlaceSourceChangesAreRespected() {
        book.lastCheckTime = now
        assertNull(refresh.begin(book, now + 1))
        val request = requireNotNull(refresh.begin(book, now * 2))
        book.origin = "another"
        assertFalse(request.isCurrent(book))
    }
}
