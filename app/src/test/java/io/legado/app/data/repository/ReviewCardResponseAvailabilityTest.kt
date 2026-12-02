package io.legado.app.data.repository

import io.legado.app.domain.model.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ReviewCardResponseAvailabilityTest {
    private val rule = ReviewCardTypeRule(provider = "rule", listRule = "items", payloadRule = "json")
    private fun request(extraUrl: String = "", available: Boolean = false,
        existing: List<ReviewCardPlacement> = emptyList()) = ReviewCardRequest(
        "id", "extracted body is not raw response", "https://example.test/chapter", 1,
        ReviewCardRules(extraUrl, mapOf("authorSay" to rule)), existing,
        responseAvailable = available)

    @Test fun missingRawResponseDoesNotParseExtractedBodyOrRequestAgain() = runTest {
        var fetches = 0
        var parses = 0
        val result = RuleReviewCardRepository(fetch = { fetches++; error("no request") },
            parse = { _, _, _, _ -> parses++; emptyList() }).load(request())
        val status = result.diagnostics.first { it.kind == "authorSay" }
        assertEquals("failed", status.status)
        assertEquals("response_unavailable", status.reason)
        assertEquals(0, fetches)
        assertEquals(0, parses)
    }

    @Test fun missingResponseFallsBackOnlyToItsOwnKind() = runTest {
        val existing = listOf(ReviewCardPlacement("godReview", "old god", 1),
            ReviewCardPlacement("authorSay", "old author", null))
        val result = RuleReviewCardRepository(parse = { _, _, _, _ -> error("no parse") })
            .load(request(existing = existing))
        assertEquals(existing, result.cards)
        assertEquals("fallback", result.diagnostics.first { it.kind == "authorSay" }.status)
        assertEquals("body", result.diagnostics.first { it.kind == "godReview" }.status)
    }

    @Test fun explicitSharedRequestStillWorksWithoutRawBody() = runTest {
        var fetches = 0
        val expected = ReviewCardPlacement("authorSay", "new author", null)
        val result = RuleReviewCardRepository(fetch = { fetches++; ReviewCardResponse("raw shared", "https://example.test/api") },
            parse = { _, _, body, _ -> assertEquals("raw shared", body); listOf(expected) })
            .load(request(extraUrl = "https://example.test/api"))
        assertEquals(1, fetches)
        assertEquals(listOf(expected), result.cards)
    }

    @Test fun availableResponseIsPassedUnchangedToSelectors() = runTest {
        var parsed: String? = null
        val result = RuleReviewCardRepository(parse = { _, _, body, _ -> parsed = body; emptyList() })
            .load(request(available = true))
        assertEquals("extracted body is not raw response", parsed)
        assertEquals("empty", result.diagnostics.first { it.kind == "authorSay" }.status)
    }
}
