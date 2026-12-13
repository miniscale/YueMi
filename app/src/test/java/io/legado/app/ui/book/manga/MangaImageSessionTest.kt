package io.legado.app.ui.book.manga

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.rule.ContentRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MangaImageSessionTest {
    @Test fun backgroundRequestsKeepBookAndImageRuleSnapshots() {
        val book = Book(bookUrl = "book-a", origin = "source-a", name = "old")
        val source = BookSource(
            bookSourceUrl = "source-a",
            header = "old-header",
            ruleContent = ContentRule(imageDecode = "old-decode"),
        )
        val session = MangaImageSession(book, source)
        assertTrue(session.matches(book, source))
        book.bookUrl = "book-b"
        book.origin = "source-b"
        book.name = "new"
        source.header = "new-header"
        source.ruleContent!!.imageDecode = "new-decode"

        assertEquals("book-a", session.book!!.bookUrl)
        assertEquals("source-a", session.book.origin)
        assertEquals("old", session.book.name)
        assertEquals("old-header", session.source!!.header)
        assertEquals("old-decode", session.source.ruleContent!!.imageDecode)
        assertFalse(session.matches(book, source))
    }

    @Test fun sharedImageUrlsHaveDifferentBookAndSourceCacheKeys() {
        val key = MangaImageSession.cacheKey("book-a", "source-a", "image")
        assertEquals(key, MangaImageSession.cacheKey("book-a", "source-a", "image"))
        assertNotEquals(key, MangaImageSession.cacheKey("book-b", "source-a", "image"))
        assertNotEquals(key, MangaImageSession.cacheKey("book-a", "source-b", "image"))
        assertNotEquals(key, MangaImageSession.cacheKey("book-a", "source-a", "another-image"))
    }

    @Test fun replacingTheSourceOrChangingItsImageRuleStartsANewSession() {
        val book = Book(bookUrl = "book", origin = "source")
        val source = BookSource(bookSourceUrl = "source", ruleContent = ContentRule(imageDecode = "a"))
        val session = MangaImageSession(book, source)
        assertFalse(session.matches(book, source.copy()))
        source.ruleContent!!.imageDecode = "b"
        assertFalse(session.matches(book, source))
    }
}
