package io.legado.app.service

import io.legado.app.data.entities.Book
import io.legado.app.model.CacheBook
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Test

class CacheBookServiceTest {

    @Test
    fun `empty directory load uses refreshed book boundary for all chapters`() {
        val model = mockk<CacheBook.CacheBookModel>()
        var currentBook = Book(totalChapterNum = 0)
        every { model.book } answers { currentBook }
        val requestedEnd = currentBook.lastChapterIndex
        assertEquals(-1, model.resolveCacheEndIndex(requestedEnd))

        currentBook = currentBook.copy(totalChapterNum = 4)

        assertEquals(3, model.resolveCacheEndIndex(requestedEnd))
        assertEquals(3, model.resolveCacheEndIndex(99))
    }

    @Test
    fun `explicit end preserves the inclusive limit and follows a shorter directory`() {
        val model = mockk<CacheBook.CacheBookModel>()
        var currentBook = Book(totalChapterNum = 4)
        every { model.book } answers { currentBook }
        assertEquals(0, model.resolveCacheEndIndex(0))
        assertEquals(2, model.resolveCacheEndIndex(2))

        currentBook = currentBook.copy(totalChapterNum = 2)

        assertEquals(1, model.resolveCacheEndIndex(2))
    }
}
