package io.legado.app.domain.model

import io.legado.app.domain.gateway.ReviewCardTestChapter

/** Small editor state; source code and credentials never enter Fragment arguments or saved state. */
data class ReviewCardSavedDraft(
    val rules: ReviewCardRules = ReviewCardRules(),
    val chapter: ReviewCardTestChapter = ReviewCardTestChapter(),
    val selectedKind: String = "godReview",
    val scrollY: Int = 0,
    val focusedField: String = "",
    val selectionStart: Int = 0,
    val selectionEnd: Int = 0,
    val sourceChanged: Boolean = false,
) {
    companion object {
        /** Private recovery owns the test fixture; an old reading Intent is only an initial default. */
        fun recover(initial: ReviewCardSavedDraft, saved: ReviewCardSavedDraft?,
            newContext: ReviewCardTestChapter? = null): ReviewCardSavedDraft {
            val recovered = saved ?: initial
            return if (newContext == null) recovered else recovered.copy(chapter = newContext)
        }
    }
}
