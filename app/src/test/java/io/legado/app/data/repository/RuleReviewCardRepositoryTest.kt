package io.legado.app.data.repository

import io.legado.app.domain.model.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream

class RuleReviewCardRepositoryTest {
    private val old = ReviewCardPlacement("godReview", "old", 1, "site-77")
    private fun request(provider: String = "rule", url: String = "") = ReviewCardRequest(
        identity = "draft:1", body = "body", baseUrl = "https://example.org/chapter",
        paragraphCount = 2, rules = ReviewCardRules(url, mapOf("godReview" to
            ReviewCardTypeRule(provider, "list", "payload", "index", "site"))),
        existing = listOf(old), visibleKinds = setOf("godReview"))

    @Test fun successfulEmptyDoesNotFallback() = runTest {
        val repo = RuleReviewCardRepository(parse = { _, _, _, _ -> emptyList() })
        val result = repo.load(request())
        assertTrue(result.cards.isEmpty())
        assertEquals("empty", result.diagnostics.single().status)
    }

    @Test fun failureFallsBackOnlyToSameKind() = runTest {
        val repo = RuleReviewCardRepository(parse = { _, _, _, _ -> error("secret cookie") })
        val result = repo.load(request().copy(existing = listOf(old,
            ReviewCardPlacement("authorSay", "other", null))))
        assertEquals(listOf(old), result.cards)
        assertEquals("fallback", result.diagnostics.single().status)
        assertFalse(result.toString().contains("secret cookie"))
    }

    @Test fun allHiddenDoesNotFetch() = runTest {
        var requests = 0
        val repo = RuleReviewCardRepository(fetch = { requests++; error("must not fetch") },
            parse = { _, _, _, _ -> emptyList() })
        repo.load(request(url = "request").copy(visibleKinds = emptySet()))
        assertEquals(0, requests)
    }

    @Test fun boundedReadRejectsBeforeReadingWholeEntity() {
        val stream = ByteArrayInputStream(ByteArray(2 * 1024 * 1024 + 100))
        assertThrows(IllegalArgumentException::class.java) {
            RuleReviewCardRepository.readBounded(stream)
        }
        assertTrue(stream.available() > 0)
    }

    @Test fun invalidAnchorCannotBecomeSiteIdOrChapterEnd() = runTest {
        val repo = RuleReviewCardRepository(parse = { kind, _, _, _ ->
            listOf(ReviewCardPlacement(kind, "new", 77, "1")) })
        val result = repo.load(request())
        assertEquals(listOf(old), result.cards)
        assertEquals("fallback", result.diagnostics.single().status)
    }

    @Test fun missingFieldsDoNotStartChapterRequest() = runTest {
        var requests = 0
        val repo = RuleReviewCardRepository(fetch = { requests++; error("not expected") },
            parse = { _, _, _, _ -> emptyList() })
        val input = request(url = "one").let { it.copy(rules = it.rules.copy(types = mapOf(
            "godReview" to ReviewCardTypeRule("rule", "list", "payload")))) }
        val result = repo.load(input)
        assertEquals(0, requests)
        assertEquals("missing_fields", result.diagnostics.single().reason)
    }

    @Test fun exactResponseLimitIsAccepted() {
        val bytes = ByteArray(RuleReviewCardRepository.MAX_RESPONSE_BYTES)
        assertArrayEquals(bytes, RuleReviewCardRepository.readBounded(ByteArrayInputStream(bytes)))
    }

    @Test fun slowOptionalRequestFallsBackWithinReaderBudget() = runTest {
        var closed = false
        var parses = 0
        val repo = RuleReviewCardRepository(fetch = {
            try {
                kotlinx.coroutines.delay(30_000)
                ReviewCardResponse("late", "https://example.org")
            } finally { closed = true }
        }, parse = { _, _, _, _ -> parses++; emptyList() }, requestTimeoutMillis = 1_200L)
        val started = testScheduler.currentTime
        val result = repo.load(request(url = "one"))
        assertEquals(1_200L, testScheduler.currentTime - started)
        assertTrue(closed)
        assertEquals(0, parses)
        assertEquals(listOf(old), result.cards)
        assertEquals("request_timeout", result.diagnostics.single().reason)
    }

    @Test fun enclosingTimeoutIsNotConsumedAsOptionalRequestFailure() = runTest {
        val repo = RuleReviewCardRepository(fetch = {
            kotlinx.coroutines.delay(30_000)
            ReviewCardResponse("late", "https://example.org")
        }, parse = { _, _, _, _ -> emptyList() }, requestTimeoutMillis = 1_200L)
        val failure = runCatching {
            kotlinx.coroutines.withTimeout(100L) { repo.load(request(url = "one")) }
        }.exceptionOrNull()
        assertTrue(failure is kotlinx.coroutines.TimeoutCancellationException)
        assertEquals(100L, testScheduler.currentTime)
    }

    @Test fun optionalBudgetDoesNotChangeFastEmptySuccess() = runTest {
        val repo = RuleReviewCardRepository(fetch = {
            kotlinx.coroutines.delay(100)
            ReviewCardResponse("ok", "https://example.org")
        }, parse = { _, _, _, _ -> emptyList() }, requestTimeoutMillis = 1_200L)
        val result = repo.load(request(url = "one"))
        assertTrue(result.cards.isEmpty())
        assertEquals("empty", result.diagnostics.single().status)
    }

    @Test fun optionalBudgetPreservesExplicitCancellation() = runTest {
        val cancelled = kotlinx.coroutines.CancellationException("chapter changed")
        val repo = RuleReviewCardRepository(fetch = { throw cancelled },
            parse = { _, _, _, _ -> emptyList() }, requestTimeoutMillis = 1_200L)
        val failure = runCatching { repo.load(request(url = "one")) }.exceptionOrNull()
        assertTrue(failure is kotlinx.coroutines.CancellationException)
        assertEquals(cancelled.message, failure?.message)
        // Debug stacktrace recovery may copy an exception across the timeout coroutine boundary.
        assertTrue(generateSequence(failure) { it.cause }.any { it === cancelled })
    }

    @Test fun chapterRequestIsSharedAcrossTypes() = runTest {
        var requests = 0
        val repo = RuleReviewCardRepository(fetch = {
            requests++; ReviewCardResponse("response", "https://example.org")
        }, parse = { _, _, _, _ -> emptyList() })
        val input = request(url = "one").let { it.copy(
            rules = it.rules.copy(types = it.rules.types + ("authorSay" to ReviewCardTypeRule("rule", "l", "p"))),
            visibleKinds = setOf("godReview", "authorSay")) }
        repo.load(input)
        assertEquals(1, requests)
    }
}
