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

/** 将真实 HTTP 响应与请求前捕获的账号身份及提取后的章节内容快照关联。 */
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

    /** 在详情页 HTTP 请求前捕获书源与账号身份，复用时不能反推原请求身份。 */
    fun beginBookInfo(source: BookSource, book: Book): BookInfoHandle = BookInfoHandle(
        source, book,
        CardReviewGatewayFactory.sourceAuthFingerprint(source, book.bookUrl, book.bookUrl)
    )

    /** 仅记录已确认与同一 Book 当前原始 tocHtml 一致的响应。 */
    fun rememberBookInfo(handle: BookInfoHandle, raw: String, responseBase: String) {
        val book = handle.book
        if (book.bookUrl != handle.bookUrl || handle.source.bookSourceUrl != handle.sourceUrl) return
        if (raw.isEmpty() || book.tocHtml != raw || book.tocUrl != book.bookUrl) return
        if (CardReviewGatewayFactory.sourceAuthFingerprint(handle.source, book.bookUrl, book.bookUrl) != handle.fingerprint) return
        tocProvenance.remember(book, book.bookUrl, handle.fingerprint, raw, responseBase)
    }

    /** 复用 tocHtml 时，只有原详情请求的来源记录匹配，才能用于卡片响应缓存。 */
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

    /** 必须在章节 HTTP 请求或 JS 执行前调用，不能等收到需认证的响应后再捕获身份。 */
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

    /** 缓存失败不影响普通章节解析；取消异常仍向调用方传播。 */
    suspend fun record(handle: Handle?, extracted: String, body: String, responseBase: String) = withContext(Dispatchers.IO) {
        if (handle == null) return@withContext
        currentCoroutineContext().ensureActive()
        try {
            if (!handle.isCurrent()) return@withContext
            cache.put(handle.identity, extracted, ReviewCardResponse(body, handle.capturedResponseBase ?: responseBase))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // 可选的私有缓存失败时，不影响已成功获取的章节。
        }
        currentCoroutineContext().ensureActive()
    }

    /** 历史章节若无真实响应则按缓存未命中处理，不合成 HTML 响应体。 */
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
