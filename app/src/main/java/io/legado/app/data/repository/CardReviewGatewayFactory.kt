package io.legado.app.data.repository

import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.rule.ReviewCardRule
import io.legado.app.data.entities.rule.ReviewCardTypeRuleEntity
import io.legado.app.domain.gateway.RuleReviewCardGateway
import io.legado.app.domain.model.ReviewCardResponse
import io.legado.app.domain.model.ReviewCardRules
import io.legado.app.domain.model.ReviewCardTypeRule
import io.legado.app.help.CacheManager
import io.legado.app.help.http.CookieManager
import io.legado.app.model.analyzeRule.AnalyzeRule
import io.legado.app.utils.NetworkUtils
import java.net.URI
import io.legado.app.model.analyzeRule.AnalyzeRule.Companion.setChapter
import io.legado.app.model.analyzeRule.AnalyzeRule.Companion.setCoroutineContext
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.utils.GSON
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import java.io.FilterInputStream

/** Builds an isolated chapter engine; source edits are never saved or reloaded by this path. */
object CardReviewGatewayFactory {
    /**
     * IO-only identity for reader publication and private draft recovery. No header JS is evaluated.
     * Callers must pass the book/chapter URLs as well, since their cookies can live on another host.
     * Only the digest leaves this method; login data, source variables and cookies are never logged.
     */
    fun sourceAuthFingerprint(source: BookSource, vararg urls: String): String {
        val domains = (listOf(source.bookSourceUrl, source.ruleReview?.cardRules?.chapterUrl.orEmpty()) + urls)
            .mapNotNull { raw -> runCatching {
                val uri = URI(raw.substringBefore(",{"))
                uri.host?.takeIf { uri.scheme == "https" || uri.scheme == "http" }
                    ?.let { NetworkUtils.getSubDomain("${uri.scheme}://$it") }
            }.getOrNull() }.filter { it.isNotBlank() }.distinct().sorted()
        val values = mutableListOf(GSON.toJson(source), source.getLoginHeader().orEmpty(),
            CacheManager.get("userInfo_${source.getKey()}").orEmpty(), source.getVariable())
        values += sourceRevisionFingerprint(source)
        domains.forEach { domain ->
            values += domain
            values += CookieManager.getCookieNoSession(domain)
            values += CookieManager.getSessionCookie(domain).orEmpty()
        }
        return ReviewCardAuthFingerprint.hash(*values.toTypedArray())
    }

    /** IO-only persisted source revision, separate from cookies so body fallback cannot hide edits. */
    fun sourceRevisionFingerprint(source: BookSource): String =
        ReviewCardSourceRevision.fingerprint(source.bookSourceUrl) { key ->
            appDb.bookSourceDao.getBookSource(key)?.let { current ->
                GSON.toJson(current.copy(respondTime = 0L, weight = 0, customOrder = 0))
            }
        }

    /** The shared bounded transport for explicit chapter tests and the optional card request. */
    internal suspend fun fetchResponse(url: String, baseUrl: String, source: BookSource,
        book: Book, chapter: BookChapter, requestTimeoutMillis: Long? = null): ReviewCardResponse {
        require(requestTimeoutMillis == null || requestTimeoutMillis > 0)
        val context = currentCoroutineContext()
        var responseCall: Call? = null
        return AnalyzeUrl(url, baseUrl = baseUrl, source = source, ruleData = book,
            chapter = chapter, coroutineContext = context,
            readTimeout = minOf(15_000L, requestTimeoutMillis ?: 15_000L),
            callTimeout = minOf(30_000L, requestTimeoutMillis ?: 30_000L))
            .getResponseAwait { responseCall = it }.use { response ->
                val call = checkNotNull(responseCall)
                suspendCancellableCoroutine { continuation ->
                    // Cancel transport IO; only the reading thread may close the body via use.
                    continuation.invokeOnCancellation { call.cancel() }
                    try {
                        context.ensureActive()
                        check(response.isSuccessful) { "request_failed" }
                        val body = checkNotNull(response.body) { "empty_response" }
                        val stream = object : FilterInputStream(body.byteStream()) {
                            override fun read(b: ByteArray, off: Int, len: Int): Int {
                                context.ensureActive()
                                return super.read(b, off, len)
                            }
                        }
                        val bytes = RuleReviewCardRepository.readBounded(stream)
                        continuation.resume(ReviewCardResponse(bytes.toString(
                            body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8),
                            response.request.url.toString()))
                    } catch (error: Exception) {
                        continuation.resumeWithException(error)
                    }
                }
            }
    }

    /** Capture entities and authentication on IO before scheduling a live or draft request. */
    fun create(source: BookSource, book: Book, chapter: BookChapter,
        requestTimeoutMillis: Long? = null): RuleReviewCardGateway {
        require(requestTimeoutMillis == null || requestTimeoutMillis > 0)
        val sourceJson = GSON.toJson(source)
        val bookJson = GSON.toJson(book)
        val chapterJson = GSON.toJson(chapter)
        val authSource = GSON.fromJson(sourceJson, BookSource::class.java)
        val bookUrl = book.bookUrl
        val chapterUrl = chapter.url
        val expected = sourceAuthFingerprint(authSource, bookUrl, chapterUrl)
        val auth = ReviewCardAuthGuard(expected) { sourceAuthFingerprint(authSource, bookUrl, chapterUrl) }
        return RuleReviewCardGateway { request ->
            withContext(Dispatchers.IO) { auth.run {
                // Each invocation gets fresh rule variables, including concurrent tests of one draft.
                val sourceCopy = GSON.fromJson(sourceJson, BookSource::class.java)
                val bookCopy = GSON.fromJson(bookJson, Book::class.java)
                val chapterCopy = GSON.fromJson(chapterJson, BookChapter::class.java)
                val context = currentCoroutineContext()
                fun analyzer(value: Any, base: String): AnalyzeRule =
                    AnalyzeRule(bookCopy, sourceCopy).setChapter(chapterCopy)
                        .setCoroutineContext(context).setContent(value, base)
                RuleReviewCardRepository(
                    fetch = { url ->
                        fetchResponse(url, request.baseUrl, sourceCopy, bookCopy, chapterCopy, requestTimeoutMillis)
                    },
                    parse = { kind, rule, body, base ->
                        val root = analyzer(body, base)
                        RuleReviewCardParser(
                            elements = { root.getElements(it) },
                            string = { row, selector -> analyzer(row, base).getString(selector) },
                        ).parse(kind, rule)
                    },
                    requestTimeoutMillis = requestTimeoutMillis,
                ).load(request).copy(contextFingerprint = expected)
            } }
        }
    }
}

