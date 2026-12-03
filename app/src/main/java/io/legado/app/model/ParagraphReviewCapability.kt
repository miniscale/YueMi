package io.legado.app.model

import io.legado.app.domain.model.ParagraphReviewContext
import kotlinx.coroutines.CancellationException

/**
 * Shared opt-in gate for reader navigation and repository context resolution.
 * Function presence alone is insufficient: the source returns null when native reviews are disabled.
 * Evaluation is supplied by the caller so source code stays off the UI thread.
 */
object ParagraphReviewCapability {
    const val CONTEXT_SCRIPT = """
        typeof getNativeParagraphReviewContext === 'function' &&
        typeof getNativeParagraphReviews === 'function' &&
        typeof getNativeParagraphReplies === 'function'
            ? getNativeParagraphReviewContext(__paragraphId) : null
    """

    /** A source must return the requested paragraph verbatim, including the title sentinel -1. */
    fun parseContext(paragraphId: String, json: String?): ParagraphReviewContext? =
        json?.let(ParagraphReviewProtocol::parseContext)?.takeIf { it.paragraphId == paragraphId }

    /** Finish capability resolution before any UI operation; cancellation never triggers fallback. */
    internal suspend fun route(
        paragraphId: String,
        evaluate: suspend () -> String?,
        isActive: () -> Boolean,
        openNative: (ParagraphReviewContext) -> Boolean,
        openLegacy: () -> Unit,
    ) {
        val context = try {
            parseContext(paragraphId, evaluate())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (!isActive()) return
        if (context == null || !openNative(context)) openLegacy()
    }
}
