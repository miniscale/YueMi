package io.legado.app.model

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookProgress
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ReadingProgressGuardTest {
    private val book = Book(bookUrl = "source-a", name = "书", author = "作者")

    @Test fun delayedResultAndDialogConfirmationCannotCrossSessions() {
        val guard = ReadingProgressGuard()
        guard.onBookChanged(book)
        val session = guard.capture(book)
        val progress = BookProgress(book)
        assertTrue(guard.matches(session, progress))
        guard.onBookChanged(book.copy(bookUrl = "other", name = "另一本"))
        assertFalse(guard.matches(session, progress))
        guard.onBookChanged(book)
        assertFalse(guard.matches(session, progress))
    }

    @Test fun cloudIdentityAllowsDifferentSourceButRejectsOtherAuthor() {
        val guard = ReadingProgressGuard()
        guard.onBookChanged(book)
        val session = guard.capture(book)
        assertTrue(guard.matches(session, BookProgress(book.copy(bookUrl = "source-b"))))
        assertFalse(guard.matches(session, BookProgress(book.copy(author = "别人"))))
    }

    @Test fun delayedResponseIsRejectedAndVisibleDialogRechecksBeforeApply() = runTest {
        val guard = ReadingProgressGuard()
        val bookA = book
        val bookB = book.copy(bookUrl = "source-b", name = "另一本")
        guard.onBookChanged(bookA)
        val requestSession = guard.capture(bookA)
        val response = CompletableDeferred<BookProgress>()
        val request = async { response.await() }

        guard.onBookChanged(bookB)
        response.complete(BookProgress(bookA))
        assertFalse(guard.matches(requestSession, request.await()))

        // 模拟响应先到并展示确认框，用户确认前又切换阅读会话。
        guard.onBookChanged(bookA)
        val dialogSession = guard.capture(bookA)
        assertTrue(guard.matches(dialogSession, BookProgress(bookA)))
        guard.onBookChanged(bookB)
        assertFalse(guard.matches(dialogSession, BookProgress(bookA)))
    }

    @Test fun sourceSwitchInvalidatesOldSessionAndCannotCaptureStaleSource() {
        val guard = ReadingProgressGuard()
        guard.onBookChanged(book)
        val session = guard.capture(book)
        val replacement = book.copy(bookUrl = "source-b")
        guard.onBookChanged(replacement)
        assertFalse(guard.matches(session, BookProgress(book)))
        assertFalse(guard.matches(guard.capture(book), BookProgress(book)))
        assertTrue(guard.matches(guard.capture(replacement), BookProgress(book)))
    }

    @Test fun applyingProgressUsesTheSameGateAsBookSwitch() {
        val guard = ReadingProgressGuard()
        guard.onBookChanged(book)
        val session = guard.capture(book)
        val progress = BookProgress(book)
        var applied = false
        assertTrue(guard.runIfCurrent(session, progress) { applied = true })
        assertTrue(applied)
        guard.onBookChanged(book.copy(bookUrl = "other"))
        applied = false
        assertFalse(guard.runIfCurrent(session, progress) { applied = true })
        assertFalse(applied)
    }

    @Test fun replacingSameBookKeepsSessionButExplicitInvalidationRejectsOldConfirmation() {
        val guard = ReadingProgressGuard()
        guard.onBookChanged(book)
        val session = guard.capture(book)
        guard.onBookChanged(book.copy())
        assertTrue(guard.matches(session, BookProgress(book)))
        guard.invalidate()
        assertFalse(guard.matches(session, BookProgress(book)))
    }
}
