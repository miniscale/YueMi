package io.legado.app.data.repository

import io.legado.app.data.dao.BookDao
import io.legado.app.data.dao.BookChapterDao
import io.legado.app.data.dao.BookSourceDao
import io.legado.app.data.entities.BookSource
import io.legado.app.domain.gateway.ReviewSettingsContextGateway
import io.legado.app.domain.model.ReviewSettingsContext
import io.legado.app.domain.model.ReviewSettingsIdentity
import io.legado.app.model.NativeReviewCardDiagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Local-only validation for settings navigation. Deleted or reassigned rows never expose source actions. */
class ReviewSettingsContextRepository(
    private val books: BookDao,
    private val chapters: BookChapterDao,
    private val sources: BookSourceDao,
    private val fingerprint: (BookSource, String, String) -> String =
        { source, book, chapter -> CardReviewGatewayFactory.sourceAuthFingerprint(source, book, chapter) },
) : ReviewSettingsContextGateway {
    override suspend fun resolve(identity: ReviewSettingsIdentity?): ReviewSettingsContext? = withContext(Dispatchers.IO) {
        if (identity == null || identity.sourceUrl.isBlank() || identity.bookUrl.isBlank() ||
            identity.chapterUrl.isBlank() || identity.chapterIndex < 0) return@withContext null
        val book = books.getBook(identity.bookUrl) ?: return@withContext null
        if (book.bookUrl != identity.bookUrl || book.origin != identity.sourceUrl) return@withContext null
        val chapter = chapters.getChapter(identity.bookUrl, identity.chapterIndex) ?: return@withContext null
        if (chapter.bookUrl != identity.bookUrl || chapter.url != identity.chapterUrl ||
            chapter.index != identity.chapterIndex) return@withContext null
        val source = sources.getBookSource(identity.sourceUrl) ?: return@withContext null
        if (source.bookSourceUrl != identity.sourceUrl) return@withContext null
        val cards = source.ruleReview?.cardRules
        val auth = fingerprint(source, book.bookUrl, chapter.url)
        val diagnostics = NativeReviewCardDiagnostics.latest(NativeReviewCardDiagnostics.Key(
            identity.sourceUrl, identity.bookUrl, identity.chapterUrl, identity.chapterIndex, auth))
        // Saving reading progress runs on every pause, including style navigation. Only rule inputs
        // belong in this boundary; timestamps, progress, readConfig and shelf order must not reload reviews.
        val dataFingerprint = java.security.MessageDigest.getInstance("SHA-256").digest(
            listOf(identity.sourceUrl, book.bookUrl, book.name, book.author, book.variable.orEmpty(),
                chapter.url, chapter.index.toString(), chapter.title, chapter.variable.orEmpty(), auth)
                .joinToString("") { "${it.length}:$it" }
                .toByteArray(Charsets.UTF_8)
        ).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        ReviewSettingsContext(identity, source.bookSourceName, book.name, chapter.title,
            listOf(cards?.godReview?.provider ?: "body", cards?.authorReview?.provider ?: "body",
                cards?.authorSay?.provider ?: "body", cards?.chapterSay?.provider ?: "body"),
            auth, diagnostics?.takeIf { it.isNotEmpty() }?.joinToString("\n") {
                "${it.kind}: ${it.status} (${it.count}) ${it.reason}"
            }, dataFingerprint)
    }
}
