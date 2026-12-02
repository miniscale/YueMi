package io.legado.app.domain.model

/** Explicit stable identity, never inferred from a mutable reader singleton. */
data class ReviewSettingsIdentity(val sourceUrl: String, val bookUrl: String, val chapterUrl: String, val chapterIndex: Int)

/** Local capability snapshot; provider selection is not a claim that data was fetched. */
data class ReviewSettingsContext(
    val identity: ReviewSettingsIdentity,
    val sourceName: String,
    val bookName: String,
    val chapterName: String,
    val providers: List<String>,
    val fingerprint: String,
    val diagnostic: String? = null,
    val dataFingerprint: String = fingerprint,
)
