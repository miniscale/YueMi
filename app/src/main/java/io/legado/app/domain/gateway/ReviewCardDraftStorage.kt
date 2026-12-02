package io.legado.app.domain.gateway

import io.legado.app.domain.model.ReviewCardSavedDraft

/** Private recovery storage, never the book-source database. Calls run on IO. */
interface ReviewCardDraftStorage {
    suspend fun restore(): ReviewCardSavedDraft?
    suspend fun save(draft: ReviewCardSavedDraft)
    suspend fun clear()
    /** Explicitly discard the old source snapshot after a source/account context conflict. */
    suspend fun useCurrentSource()
}
