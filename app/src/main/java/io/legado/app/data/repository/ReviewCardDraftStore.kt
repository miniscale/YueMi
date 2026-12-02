package io.legado.app.data.repository

import com.google.gson.Gson
import io.legado.app.domain.model.ReviewCardRules
import io.legado.app.domain.model.ReviewCardSavedDraft

/**
 * Bounded, source-keyed recovery envelope. The IO adapter must live in app-private no-backup storage.
 * It intentionally cannot save a BookSource; restoring it never executes rules or starts requests.
 */
class ReviewCardDraftStore(
    private val sourceKey: String,
    private val read: () -> String?,
    private val write: (String) -> Unit,
    private val delete: () -> Unit,
) {
    data class Saved(val source: String, val draft: ReviewCardSavedDraft, val authFingerprint: String = "")
    private data class Envelope(val v: Int, val key: String, val saved: Saved)
    private val gson = Gson()

    @Synchronized
    fun restore(): Saved? = runCatching {
        val raw = read() ?: return null
        require(raw.length <= MAX_BYTES && raw.toByteArray(Charsets.UTF_8).size <= MAX_BYTES)
        val value = gson.fromJson(raw, Envelope::class.java)
        require(value.v == 1 && value.key == sourceKey && value.saved.source.isNotBlank())
        val draft = value.saved.draft
        require(draft.selectedKind in ReviewCardRules.kinds)
        require(draft.scrollY >= 0 && draft.selectionStart >= 0 && draft.selectionEnd >= 0)
        value.saved.copy(authFingerprint = value.saved.authFingerprint.orEmpty())
    }.getOrNull()

    @Synchronized
    fun save(source: String, draft: ReviewCardSavedDraft, authFingerprint: String = "") {
        require(source.length <= MAX_BYTES && draft.chapter.body.length <= RuleReviewCardRepository.MAX_RESPONSE_BYTES)
        require(authFingerprint.isEmpty() || authFingerprint.matches(Regex("[0-9a-f]{64}")))
        val raw = gson.toJson(Envelope(1, sourceKey, Saved(source, draft, authFingerprint)))
        require(raw.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { "draft_limit" }
        write(raw)
    }

    @Synchronized
    fun clear() = delete()

    companion object { const val MAX_BYTES = 8 * 1024 * 1024 }
}
