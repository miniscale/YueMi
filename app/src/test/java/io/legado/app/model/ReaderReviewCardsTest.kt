package io.legado.app.model

import io.legado.app.domain.model.ReviewCardPlacement
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class ReaderReviewCardsTest {
    private fun source(kind: String, text: String = "text", site: String = "999"): String {
        val payload = when (kind) {
            "chapterSay" -> """{"v":1,"kind":"chapterSay","totalCount":0,"reviews":[]}"""
            "authorSay" -> """{"v":1,"kind":"authorSay","authorName":"a","avatarUrl":"","text":"$text","groups":[],"replyCount":0,"footer":""}"""
            else -> """{"v":1,"kind":"$kind","text":"$text","paragraphId":"$site"}"""
        }
        return "native://review,{\"nativeCard\":\"" + Base64.getEncoder().encodeToString(payload.toByteArray()) + "\"}"
    }
    private fun img(source: String) = "<img src=\"$source\">"

    @Test fun ordinaryParagraphsExcludeImagesBlankAndSpecialHtml() {
        val input = listOf("　第一段", "", "<img src=\"plain.svg\">", "<html>special</html>", "<usehtml>x</usehtml>", "<title>title</title>", "[newpage]", "第二段")
        val snapshot = ReaderReviewCards.snapshot(input)
        assertEquals(2, snapshot.paragraphCount)
        val card = ReviewCardPlacement("godReview", source("godReview"), 2, "999")
        assertEquals(input + img(card.source), snapshot.merge(listOf(card), setOf("godReview")))
    }

    @Test fun existingMetadataAnchorsByBodyPositionNeverSiteId() {
        val native = source("godReview")
        val snapshot = ReaderReviewCards.snapshot(listOf("first", img(native), "second"))
        assertEquals(1, snapshot.existing.single().paragraphIndex)
        assertEquals("999", snapshot.existing.single().siteParagraphId)
        assertEquals(listOf("first", img(native), "second"), snapshot.merge(snapshot.existing, setOf("godReview")))
    }

    @Test fun successEmptyRemovesAllOldKindsAndPreservesUnknownSvg() {
        val unknown = "<img src=\"data:image/svg+xml;base64,plain\">"
        val input = listOf("first", img(source("godReview")), img(source("authorReview")), unknown,
            img(source("authorSay")), img(source("chapterSay")), "second")
        assertEquals(listOf("first", unknown, "second"), ReaderReviewCards.snapshot(input).merge(emptyList(), setOf("godReview")))
    }

    @Test fun replacesDeduplicatesAndHidesOnlyRecognizedCards() {
        val new = ReviewCardPlacement("godReview", source("godReview", "new"), 1)
        val unknown = "<img src=\"data:image/svg+xml;base64,plain\">"
        val snapshot = ReaderReviewCards.snapshot(listOf("first", img(source("godReview", "old")), unknown, "second"))
        assertEquals(listOf("first", img(new.source), unknown, "second"), snapshot.merge(listOf(new, new), setOf("godReview")))
        assertEquals(listOf("first", unknown, "second"), snapshot.merge(listOf(new), emptySet()))
    }

    @Test fun invalidParagraphAnchorIsNotMovedToChapterEnd() {
        val snapshot = ReaderReviewCards.snapshot(listOf("one"))
        listOf<Int?>(null, 0, 2).forEach { anchor ->
            assertEquals(listOf("one"), snapshot.merge(listOf(ReviewCardPlacement("godReview", source("godReview"), anchor)), setOf("godReview")))
        }
    }

    @Test fun chapterKindsAlwaysFollowBodyEvenWithStrayAnchor() {
        val snapshot = ReaderReviewCards.snapshot(listOf("one", "two"))
        val cards = listOf("authorSay", "chapterSay").map { ReviewCardPlacement(it, source(it), 1) }
        assertEquals(listOf("one", "two") + cards.map { img(it.source) }, snapshot.merge(cards, setOf("authorSay", "chapterSay")))
        assertTrue(ReaderReviewCards.snapshot(listOf("one") + cards.map { img(it.source) }).existing.all { it.paragraphIndex == null })
    }

    @Test fun mixedTextAndMultipleCarriersPreserveEveryBodyCharacter() {
        val old = source("godReview")
        val input = listOf("prefix" + img(old) + "suffix" + img(source("authorReview")), "tail")
        val snapshot = ReaderReviewCards.snapshot(input)
        assertEquals(2, snapshot.paragraphCount)
        assertEquals(2, snapshot.existing.size)
        assertTrue(snapshot.existing.all { it.paragraphIndex == 1 })
        assertEquals(listOf("prefixsuffix", "tail"), snapshot.merge(emptyList(), emptySet()))
    }

    @Test fun legacyMetadataSvgIsRecognizedWithoutConvertingItsSource() {
        val legacy = source("godReview").replace("native://review", "data:image/svg+xml;base64,PHN2Zy8+")
        val snapshot = ReaderReviewCards.snapshot(listOf("one", img(legacy)))
        assertEquals(legacy, snapshot.existing.single().source)
        assertEquals(listOf("one", img(legacy)), snapshot.merge(snapshot.existing, setOf("godReview")))
        assertEquals(listOf("one"), snapshot.merge(snapshot.existing, emptySet()))
    }

    @Test fun malformedMetadataAndUnrecognizedSvgStayUntouched() {
        val malformed = "<img src=\"data:image/svg+xml;base64,abc,{\"nativeCard\":\"bad\"}\">"
        val snapshot = ReaderReviewCards.snapshot(listOf("one", malformed))
        assertTrue(snapshot.existing.isEmpty())
        assertEquals(listOf("one", malformed), snapshot.merge(emptyList(), emptySet()))
    }

    @Test fun singleQuotedImportedCarrierBecomesCanonical() {
        val carrier = source("godReview")
        val snapshot = ReaderReviewCards.snapshot(listOf("one", "<img src='$carrier'>"))
        assertEquals(carrier, snapshot.existing.single().source)
        assertEquals(listOf("one", img(carrier)), snapshot.merge(snapshot.existing, setOf("godReview")))
    }

    @Test fun textNextToOrdinaryImageCountsAsBody() {
        val snapshot = ReaderReviewCards.snapshot(listOf("<img src=\"plain\">", "<img src=\"other\">body"))
        assertEquals(1, snapshot.paragraphCount)
    }

    @Test fun authChangeDropsCardsButPreservesBodyForLayout() = kotlinx.coroutines.test.runTest {
        val snapshot = ReaderReviewCards.snapshot(listOf("body", img(source("godReview")), "tail"))
        var validations = 0
        var cookie = "before"
        val actual = snapshot.mergeLoaded(setOf("godReview"), { validations++ }) {
            io.legado.app.data.repository.ReviewCardAuthGuard("before") { cookie }.run {
                cookie = "after" // Simulate Set-Cookie applied before the optional response returns.
                io.legado.app.domain.model.ReviewCardResult("identity", snapshot.existing, emptyList())
            }
        }
        assertEquals(listOf("body", "tail"), actual)
        assertEquals(1, validations)
    }

    @Test fun authChangeCannotPublishBodyForSupersededLayout() = kotlinx.coroutines.test.runTest {
        val snapshot = ReaderReviewCards.snapshot(listOf("body"))
        val cancelled = kotlinx.coroutines.CancellationException("superseded")
        val failure = runCatching {
            snapshot.mergeLoaded(setOf("godReview"), { throw cancelled }) {
                throw io.legado.app.data.repository.ReviewCardContextChangedException()
            }
        }.exceptionOrNull()
        assertSame(cancelled, failure)
    }

    @Test fun ordinaryCancellationNeverFallsBackToBody() = kotlinx.coroutines.test.runTest {
        val snapshot = ReaderReviewCards.snapshot(listOf("body"))
        val cancelled = kotlinx.coroutines.CancellationException("cancelled")
        var validations = 0
        val failure = runCatching {
            snapshot.mergeLoaded(setOf("godReview"), { validations++ }) { throw cancelled }
        }.exceptionOrNull()
        assertSame(cancelled, failure)
        assertEquals(0, validations)
    }

    @Test fun unchangedAuthMergesLoadedCards() = kotlinx.coroutines.test.runTest {
        val snapshot = ReaderReviewCards.snapshot(listOf("body"))
        val card = ReviewCardPlacement("godReview", source("godReview"), 1)
        assertEquals(listOf("body", img(card.source)), snapshot.mergeLoaded(setOf("godReview"), {}) {
            io.legado.app.domain.model.ReviewCardResult("identity", listOf(card), emptyList())
        })
    }

    @Test fun slowChapterRequestReturnsBodyAndExistingCardsAfterBudget() = kotlinx.coroutines.test.runTest {
        val carrier = source("godReview")
        val snapshot = ReaderReviewCards.snapshot(listOf("body", img(carrier), "tail"))
        val repo = io.legado.app.data.repository.RuleReviewCardRepository(fetch = {
            kotlinx.coroutines.delay(30_000)
            error("late response must not be parsed")
        }, parse = { _, _, _, _ -> error("must not parse") },
            requestTimeoutMillis = ReaderReviewCards.OPTIONAL_REQUEST_TIMEOUT_MILLIS)
        var validated = false
        val actual = snapshot.mergeLoaded(setOf("godReview"), { validated = true }) {
            repo.load(io.legado.app.domain.model.ReviewCardRequest(
                identity = "chapter", body = "body", baseUrl = "https://example.org",
                paragraphCount = snapshot.paragraphCount,
                rules = io.legado.app.domain.model.ReviewCardRules("optional", mapOf(
                    "godReview" to io.legado.app.domain.model.ReviewCardTypeRule("rule", "list", "payload", "index"))),
                existing = snapshot.existing, visibleKinds = setOf("godReview")))
        }
        assertEquals(listOf("body", img(carrier), "tail"), actual)
        assertTrue(validated)
        assertEquals(ReaderReviewCards.OPTIONAL_REQUEST_TIMEOUT_MILLIS, testScheduler.currentTime)
    }

    @Test fun authChangeDuringTimedOutRequestDropsAllCardsAndKeepsBody() = kotlinx.coroutines.test.runTest {
        val kinds = setOf("godReview", "authorReview", "authorSay", "chapterSay")
        val ordinaryImage = img("plain.svg")
        val snapshot = ReaderReviewCards.snapshot(listOf("body") +
            kinds.map { img(source(it)) } + listOf(ordinaryImage, "tail"))
        var epoch = "account-a"
        var closed = false
        var fallbackObserved = false
        var validations = 0
        val guard = io.legado.app.data.repository.ReviewCardAuthGuard(epoch) { epoch }
        val repo = io.legado.app.data.repository.RuleReviewCardRepository(fetch = {
            try {
                kotlinx.coroutines.delay(100)
                epoch = "account-b"
                kotlinx.coroutines.delay(30_000)
                error("late response must not be parsed")
            } finally { closed = true }
        }, parse = { _, _, _, _ -> error("must not parse") },
            requestTimeoutMillis = ReaderReviewCards.OPTIONAL_REQUEST_TIMEOUT_MILLIS)
        val actual = snapshot.mergeLoaded(kinds, { validations++ }) {
            guard.run {
                val result = repo.load(io.legado.app.domain.model.ReviewCardRequest(
                    identity = "chapter", body = "body", baseUrl = "https://example.org",
                    paragraphCount = snapshot.paragraphCount,
                    rules = io.legado.app.domain.model.ReviewCardRules("optional", mapOf(
                        "godReview" to io.legado.app.domain.model.ReviewCardTypeRule("rule", "list", "payload", "index"))),
                    existing = snapshot.existing, visibleKinds = kinds))
                // Prove the old card reached fallback before the auth guard rejects that result.
                fallbackObserved = result.cards.any { it.kind == "godReview" } &&
                    result.diagnostics.any { it.reason == "request_timeout" }
                result
            }
        }
        assertTrue(fallbackObserved)
        assertTrue(closed)
        assertEquals(listOf("body", ordinaryImage, "tail"), actual)
        assertEquals(1, validations)
        assertEquals(ReaderReviewCards.OPTIONAL_REQUEST_TIMEOUT_MILLIS, testScheduler.currentTime)
    }

    @Test fun duplicateExistingCardsAreReportedOnce() {
        val carrier = source("godReview")
        val snapshot = ReaderReviewCards.snapshot(listOf("one", img(carrier), img(carrier)))
        assertEquals(1, snapshot.existing.size)
        assertEquals(listOf("one", img(carrier)), snapshot.merge(snapshot.existing, setOf("godReview")))
    }
}
