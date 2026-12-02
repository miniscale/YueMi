package io.legado.app.data.repository

import io.legado.app.domain.gateway.ReviewCardTestChapter
import io.legado.app.domain.model.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ReviewCardDraftLoaderTest {
    @Test fun explicitUrlTestFetchesOneBodyAndUsesActualParagraphs() = runTest {
        var requests = 0
        val loader = ReviewCardDraftLoader(
            fetch = { requests++; ReviewCardResponse("raw", "redirected") },
            parseBody = { _, _ -> ReviewCardDraftLoader.Body(3, emptyList()) },
            loadCards = { request ->
                assertEquals("raw", request.body)
                assertEquals("redirected", request.baseUrl)
                assertEquals(3, request.paragraphCount)
                ReviewCardResult(request.identity, emptyList(), emptyList())
            },
        )
        assertEquals(0, requests)
        loader.test("id", ReviewCardRules(), ReviewCardTestChapter(bookUrl = "book", chapterUrl = "chapter"))
        assertEquals(1, requests)
    }

    @Test fun capturedResponseNeverFetchesBody() = runTest {
        val loader = ReviewCardDraftLoader(fetch = { error("unexpected network") },
            parseBody = { response, _ -> assertEquals("fixture", response.body); ReviewCardDraftLoader.Body(1, emptyList()) },
            loadCards = { ReviewCardResult(it.identity, emptyList(), emptyList()) })
        val result = loader.test("id", ReviewCardRules(), ReviewCardTestChapter(bookUrl = "book", chapterUrl = "chapter",
            body = "fixture", useCapturedResponse = true))
        assertEquals("captured", result.diagnostics.first().status)
    }

    @Test fun invalidInputsAndFailuresAreSafeAndDoNotLoadCards() = runTest {
        var requests = 0
        val loader = ReviewCardDraftLoader(fetch = { requests++; error("secret cookie") },
            parseBody = { _, _ -> error("unexpected") }, loadCards = { error("unexpected") })
        assertEquals("invalid_context", loader.test("id", ReviewCardRules(), ReviewCardTestChapter()).diagnostics.single().reason)
        assertEquals(0, requests)
        val result = loader.test("id", ReviewCardRules(), ReviewCardTestChapter(bookUrl = "book", chapterUrl = "chapter"))
        assertEquals("chapter_request_failed", result.diagnostics.single().reason)
        assertFalse(result.toString().contains("secret"))
        assertEquals(1, requests)
    }
}
