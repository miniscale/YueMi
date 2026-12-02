package io.legado.app.domain.gateway

import io.legado.app.domain.model.ReviewCardResult
import io.legado.app.domain.model.ReviewCardRules

/** Immutable explicit test target. Captured-response mode never fetches the body from the network. */
data class ReviewCardTestChapter(
    val bookUrl: String = "",
    val bookName: String = "",
    val chapterUrl: String = "",
    val chapterName: String = "",
    val chapterIndex: Int = 0,
    val body: String = "",
    val paragraphCount: Int = 0,
    val useCapturedResponse: Boolean = false,
    val chapterCount: Int = 0,
)

/** Bound to one immutable source draft; no save operation is exposed. */
fun interface ReviewCardDraftGateway {
    suspend fun test(identity: String, rules: ReviewCardRules, chapter: ReviewCardTestChapter): ReviewCardResult
    /** Revalidate completed results before publication/re-display, without making an HTTP request. */
    suspend fun isCurrent(result: ReviewCardResult): Boolean = result.contextFingerprint.isEmpty()
}
