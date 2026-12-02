package io.legado.app.data.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ReviewCardAuthTest {
    @Test fun changedEpochBeforeRequestDoesNotFetch() = runTest {
        var requests = 0
        val guard = ReviewCardAuthGuard("old") { "new" }
        try {
            guard.run { requests++; "private result" }
            fail("Changed account must be rejected")
        } catch (error: ReviewCardContextChangedException) {
            assertEquals("account_changed", error.message)
        }
        assertEquals(0, requests)
    }

    @Test fun changedEpochDuringRequestDropsOldResult() = runTest {
        var epoch = "account-a"
        val guard = ReviewCardAuthGuard(epoch) { epoch }
        try {
            guard.run { epoch = "account-b"; "account-a result" }
            fail("Old account result must not escape")
        } catch (_: ReviewCardContextChangedException) { }
    }

    @Test fun unchangedAccountReturnsNormally() = runTest {
        assertEquals("result", ReviewCardAuthGuard("same") { "same" }.run { "result" })
    }

    @Test fun cancellationIsNotConvertedToFallback() = runTest {
        val cancellation = CancellationException("cancel")
        try {
            ReviewCardAuthGuard("same") { "same" }.run<String> { throw cancellation }
            fail("Cancellation must propagate")
        } catch (error: CancellationException) { assertSame(cancellation, error) }
    }

    @Test fun cacheFingerprintSeparatesSourceAndAccountWithoutSecrets() {
        val first = ReviewCardAuthFingerprint.hash("source-a", "token-a", "sid=a")
        val second = ReviewCardAuthFingerprint.hash("source-a", "token-b", "sid=b")
        val otherSource = ReviewCardAuthFingerprint.hash("source-b", "token-a", "sid=a")
        assertEquals(64, first.length)
        assertNotEquals(first, second)
        assertNotEquals(first, otherSource)
        assertEquals(first, ReviewCardAuthFingerprint.hash("source-a", "token-a", "sid=a"))
        assertNotEquals(ReviewCardAuthFingerprint.hash("ab", "c"), ReviewCardAuthFingerprint.hash("a", "bc"))
        assertFalse(first.contains("token"))
    }
}
