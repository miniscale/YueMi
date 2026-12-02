package io.legado.app.data.repository

import io.legado.app.domain.gateway.ReviewCardDraftGateway
import io.legado.app.domain.gateway.ReviewCardTestChapter
import io.legado.app.domain.model.ReviewCardDiagnostic
import io.legado.app.domain.model.ReviewCardPlacement
import io.legado.app.domain.model.ReviewCardRequest
import io.legado.app.domain.model.ReviewCardResponse
import io.legado.app.domain.model.ReviewCardResult
import io.legado.app.domain.model.ReviewCardRules
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Explicit test orchestration. One body response is fetched only by test(), then the live card
 * gateway may make its single shared extra request. No next-page traversal or source persistence.
 */
class ReviewCardDraftLoader(
    private val fetch: suspend (String) -> ReviewCardResponse,
    private val parseBody: (ReviewCardResponse, ReviewCardTestChapter) -> Body,
    private val loadCards: suspend (ReviewCardRequest) -> ReviewCardResult,
) : ReviewCardDraftGateway {
    data class Body(val paragraphCount: Int, val cards: List<ReviewCardPlacement>)

    override suspend fun test(identity: String, rules: ReviewCardRules, chapter: ReviewCardTestChapter): ReviewCardResult {
        fun failure(reason: String) = ReviewCardResult(identity, emptyList(),
            listOf(ReviewCardDiagnostic("chapter", "failed", 0, reason)))
        if (chapter.bookUrl.isBlank() || chapter.chapterUrl.isBlank() || chapter.chapterIndex < 0) {
            return failure("invalid_context")
        }
        var stage = "chapter_request_failed"
        return try {
            val response = if (chapter.useCapturedResponse) {
                require(chapter.body.toByteArray(Charsets.UTF_8).size <= RuleReviewCardRepository.MAX_RESPONSE_BYTES)
                ReviewCardResponse(chapter.body, chapter.chapterUrl)
            } else fetch(chapter.chapterUrl)
            currentCoroutineContext().ensureActive()
            stage = "chapter_content_failed"
            val body = parseBody(response, chapter)
            require(body.paragraphCount >= 0)
            currentCoroutineContext().ensureActive()
            stage = "card_parse_failed"
            val result = loadCards(ReviewCardRequest(identity, response.body, response.baseUrl,
                body.paragraphCount, rules, body.cards))
            currentCoroutineContext().ensureActive()
            result.copy(diagnostics = listOf(ReviewCardDiagnostic("chapter",
                if (chapter.useCapturedResponse) "captured" else "loaded", body.paragraphCount)) + result.diagnostics)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // Transport/JS failures can include full source code or authorization headers.
            failure(stage)
        }
    }
}
