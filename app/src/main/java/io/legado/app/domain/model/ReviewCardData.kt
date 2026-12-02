package io.legado.app.domain.model

/** Source rules are separate from reader style and from the paragraph-review enabled flag. */
data class ReviewCardTypeRule(
    val provider: String = "body",
    val listRule: String = "",
    val payloadRule: String = "",
    val paragraphIndexRule: String = "",
    val siteParagraphIdRule: String = "",
)

data class ReviewCardRules(
    val chapterUrl: String = "",
    val types: Map<String, ReviewCardTypeRule> = emptyMap(),
) {
    companion object {
        val kinds = setOf("godReview", "authorReview", "authorSay", "chapterSay")
        val paragraphKinds = setOf("godReview", "authorReview")
    }
}

/** A null paragraphIndex means chapter end, never an unresolved paragraph anchor. */
data class ReviewCardPlacement(
    val kind: String,
    val source: String,
    val paragraphIndex: Int?,
    val siteParagraphId: String = "",
)

/** Immutable caller snapshot; identity includes source/book/chapter/rule revision/account semantics. */
data class ReviewCardRequest(
    val identity: String,
    val body: String,
    val baseUrl: String,
    val paragraphCount: Int,
    val rules: ReviewCardRules,
    val existing: List<ReviewCardPlacement> = emptyList(),
    val visibleKinds: Set<String> = ReviewCardRules.kinds,
    /** False means raw chapter response was not captured; extracted reader text is not a substitute. */
    val responseAvailable: Boolean = true,
)

data class ReviewCardResponse(val body: String, val baseUrl: String)
/** Stable reason codes only; raw transport/script errors can expose authenticated request data. */
data class ReviewCardDiagnostic(val kind: String, val status: String, val count: Int, val reason: String = "")
data class ReviewCardResult(
    val identity: String,
    val cards: List<ReviewCardPlacement>,
    val diagnostics: List<ReviewCardDiagnostic>,
    /** Opaque source/auth digest; never contains header, cookie or account text. */
    val contextFingerprint: String = "",
)
