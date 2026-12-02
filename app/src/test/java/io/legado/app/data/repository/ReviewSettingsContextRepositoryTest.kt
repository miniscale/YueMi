package io.legado.app.data.repository

import io.legado.app.data.dao.BookDao
import io.legado.app.data.dao.BookChapterDao
import io.legado.app.data.dao.BookSourceDao
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.domain.model.ReviewSettingsIdentity
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ReviewSettingsContextRepositoryTest {
    private val books = mockk<BookDao>()
    private val chapters = mockk<BookChapterDao>()
    private val sources = mockk<BookSourceDao>()
    private val identity = ReviewSettingsIdentity("source", "book", "chapter", 2)
    private val repository = ReviewSettingsContextRepository(books, chapters, sources) { _, _, _ -> "fingerprint" }

    private fun validRows() {
        every { books.getBook("book") } returns Book(bookUrl = "book", origin = "source", name = "Book")
        every { chapters.getChapter("book", 2) } returns BookChapter(bookUrl = "book", url = "chapter", index = 2, title = "Chapter")
        every { sources.getBookSource("source") } returns BookSource(bookSourceUrl = "source", bookSourceName = "Source")
    }

    @Test fun absentExplicitIdentityDoesNotGuessReader() = runTest {
        assertNull(repository.resolve(null))
    }
    @Test fun deletedSourceHidesCurrentSource() = runTest {
        validRows()
        every { sources.getBookSource("source") } returns null
        assertNull(repository.resolve(identity))
    }
    @Test fun changedBookOriginCannotReuseOldContext() = runTest {
        validRows()
        every { books.getBook("book") } returns Book(bookUrl = "book", origin = "other")
        assertNull(repository.resolve(identity))
    }
    @Test fun changedChapterCannotReuseOldContext() = runTest {
        validRows()
        every { chapters.getChapter("book", 2) } returns BookChapter(bookUrl = "book", url = "other", index = 2)
        assertNull(repository.resolve(identity))
    }
    @Test fun savingReadProgressOrAppearanceDoesNotInvalidateDataIdentity() = runTest {
        validRows()
        val book = books.getBook("book")!!
        val before = repository.resolve(identity)!!.dataFingerprint
        book.durChapterTime += 1000L
        book.durChapterPos += 20
        book.order += 1
        book.readConfig = Book.ReadConfig(pageAnim = 2)
        assertEquals(before, repository.resolve(identity)!!.dataFingerprint)
        book.variable = "changed"
        assertNotEquals(before, repository.resolve(identity)!!.dataFingerprint)
    }

    @Test fun ruleOrAccountFingerprintChangesInvalidateDataIdentity() = runTest {
        validRows()
        var account = "old"
        val repo = ReviewSettingsContextRepository(books, chapters, sources) { _, _, _ -> account }
        val before = repo.resolve(identity)!!.dataFingerprint
        account = "new"
        assertNotEquals(before, repo.resolve(identity)!!.dataFingerprint)
    }

    @Test fun verifiedIdentityExposesFourBodyProvidersWithoutFetching() = runTest {
        validRows()
        val result = repository.resolve(identity)!!
        assertEquals(identity, result.identity)
        assertEquals(listOf("body", "body", "body", "body"), result.providers)
    }
}
