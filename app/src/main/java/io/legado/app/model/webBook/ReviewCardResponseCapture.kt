package io.legado.app.model.webBook

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.repository.CardReviewGatewayFactory
import io.legado.app.data.repository.CardReviewRuleMapper
import io.legado.app.data.repository.ReviewCardResponseCache
import io.legado.app.domain.model.ReviewCardResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.io.File

/** Binds actual HTTP responses to the request's pre-fetch account and extracted chapter snapshot. */
object ReviewCardResponseCapture {
    private val cache by lazy { ReviewCardResponseCache(File(appCtx.cacheDir, "review-card-responses")) }
    private val tocProvenance = ReviewCardResponseProvenance()

    class Handle internal constructor(
        internal val identity: String,
        internal val fingerprint: String,
        internal val isCurrent: () -> Boolean,
        internal val capturedResponseBase: String? = null,
    )

    class BookInfoHandle internal constructor(
        internal val source: BookSource,
        internal val book: Book,
        internal val fingerprint: String,
        internal val bookUrl: String = book.bookUrl,
        internal val sourceUrl: String = source.bookSourceUrl,
    )

    /** Capture source/account identity before details-page HTTP; never infer it during reuse. */
    fun beginBookInfo(source: BookSource, book: Book): BookInfoHandle = BookInfoHandle(
        source, book,
        CardReviewGatewayFactory.sourceAuthFingerprint(source, book.bookUrl, book.bookUrl)
    )

    /** Record only a response proven to be the same Book's current raw tocHtml. */
    fun rememberBookInfo(handle: BookInfoHandle, raw: String, responseBase: String) {
        val book = handle.book
        if (book.bookUrl != handle.bookUrl || handle.source.bookSourceUrl != handle.sourceUrl) return
        if (raw.isEmpty() || book.tocHtml != raw || book.tocUrl != book.bookUrl) return
        if (CardReviewGatewayFactory.sourceAuthFingerprint(handle.source, book.bookUrl, book.bookUrl) != handle.fingerprint) return
        tocProvenance.remember(book, book.bookUrl, handle.fingerprint, raw, responseBase)
    }

    /** A reused tocHtml is trusted only if its original details request has matching provenance. */
    suspend fun beginFromTocHtml(source: BookSource, book: Book, chapter: BookChapter): Handle? =
        withContext(Dispatchers.IO) {
            currentCoroutineContext().ensureActive()
            try {
                val rules = CardReviewRuleMapper.fromEntity(source.ruleReview?.cardRules)
                if (rules.chapterUrl.isNotBlank() || rules.types.values.none { it.provider == "rule" }) return@withContext null
                val raw = book.tocHtml ?: return@withContext null
                val fingerprint = CardReviewGatewayFactory.sourceAuthFingerprint(source, book.bookUrl, chapter.url)
                val responseBase = tocProvenance.responseBase(book, book.bookUrl, fingerprint, raw)
                    ?: return@withContext null
                val bookUrl = book.bookUrl
                val origin = book.origin
                val chapterUrl = chapter.url
                val chapterBase = chapter.baseUrl
                val chapterIndex = chapter.index
                Handle(identity(source, book, chapter, fingerprint), fingerprint, {
                    book.bookUrl == bookUrl && book.origin == origin && chapter.url == chapterUrl &&
                        chapter.baseUrl == chapterBase && chapter.index == chapterIndex &&
                        CardReviewGatewayFactory.sourceAuthFingerprint(source, bookUrl, chapterUrl) == fingerprint
                }, responseBase)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }

    /** Call before chapter HTTP/JS evaluation, never after receiving an authenticated response. */
    suspend fun begin(source: BookSource, book: Book, chapter: BookChapter): Handle? = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        try {
            val rules = CardReviewRuleMapper.fromEntity(source.ruleReview?.cardRules)
            if (rules.chapterUrl.isNotBlank() || rules.types.values.none { it.provider == "rule" }) return@withContext null
            val bookUrl = book.bookUrl
            val origin = book.origin
            val chapterUrl = chapter.url
            val chapterBase = chapter.baseUrl
            val chapterIndex = chapter.index
            val fingerprint = CardReviewGatewayFactory.sourceAuthFingerprint(source, bookUrl, chapterUrl)
            Handle(identity(source, book, chapter, fingerprint), fingerprint, isCurrent = {
                book.bookUrl == bookUrl && book.origin == origin && chapter.url == chapterUrl &&
                    chapter.baseUrl == chapterBase && chapter.index == chapterIndex &&
                    CardReviewGatewayFactory.sourceAuthFingerprint(source, bookUrl, chapterUrl) == fingerprint
            })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    /** Cache failures must not break the ordinary chapter; cancellation still follows the caller. */
    suspend fun record(handle: Handle?, extracted: String, body: String, responseBase: String) = withContext(Dispatchers.IO) {
        if (handle == null) return@withContext
        currentCoroutineContext().ensureActive()
        try {
            if (!handle.isCurrent()) return@withContext
            cache.put(handle.identity, extracted, ReviewCardResponse(body, handle.capturedResponseBase ?: responseBase))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // An optional private cache cannot fail an otherwise valid chapter.
        }
        currentCoroutineContext().ensureActive()
    }

    /** A historical chapter without a genuine response is a miss, never a synthesized HTML body. */
    suspend fun lookup(source: BookSource, book: Book, chapter: BookChapter, extracted: String,
        fingerprint: String): ReviewCardResponse? = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        try {
            if (CardReviewGatewayFactory.sourceAuthFingerprint(source, book.bookUrl, chapter.url) != fingerprint) return@withContext null
            cache.get(identity(source, book, chapter, fingerprint), extracted)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    private fun identity(source: BookSource, book: Book, chapter: BookChapter, fingerprint: String): String =
        listOf(source.bookSourceUrl, book.origin, book.bookUrl, chapter.url, chapter.baseUrl,
            chapter.index.toString(), fingerprint).joinToString("") { "${it.length}:$it" }
}
