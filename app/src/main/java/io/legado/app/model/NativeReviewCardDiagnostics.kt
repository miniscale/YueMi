package io.legado.app.model

import io.legado.app.domain.model.ReviewCardDiagnostic
import io.legado.app.domain.model.ReviewCardResult

/** Bounded process-local history, containing no card payloads, scripts or credentials.
 * Callers publish only after accepting the current reader request ticket. Full source/auth
 * fingerprint prevents a previous rule/account result from being shown as a current result.
 */
object NativeReviewCardDiagnostics {
    data class Key(val sourceUrl: String, val bookUrl: String, val chapterUrl: String,
        val chapterIndex: Int, val contextFingerprint: String)
    private val entries = linkedMapOf<Key, List<ReviewCardDiagnostic>>()

    /** Ignores results whose authenticated context does not match the supplied key. */
    @Synchronized fun publish(key: Key, result: ReviewCardResult) {
        if (key.contextFingerprint.isBlank() || result.contextFingerprint != key.contextFingerprint) return
        val safe = result.diagnostics.take(16).map { diagnostic ->
            diagnostic.copy(kind = diagnostic.kind.safeCode(), status = diagnostic.status.safeCode(),
                reason = diagnostic.reason.safeCode())
        }
        entries.remove(key)
        entries[key] = safe
        while (entries.size > 32) entries.remove(entries.keys.first())
    }

    /** Null means no diagnosis exists for this exact local identity. Never triggers a request. */
    @Synchronized fun latest(key: Key): List<ReviewCardDiagnostic>? = entries[key]?.toList()

    private fun String.safeCode(): String = takeIf { length <= 64 && all { it.isLetterOrDigit() || it == '_' } }.orEmpty()
}
