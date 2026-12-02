package io.legado.app.data.repository

import android.util.Log
import com.script.rhino.runScriptWithContext
import io.legado.app.BuildConfig
import io.legado.app.constant.BookType
import io.legado.app.data.dao.BookChapterDao
import io.legado.app.data.dao.BookDao
import io.legado.app.data.dao.BookSourceDao
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.domain.gateway.ParagraphReviewGateway
import io.legado.app.domain.model.ParagraphReviewItem
import io.legado.app.domain.model.ParagraphReviewLocator
import io.legado.app.domain.model.ParagraphReviewPage
import io.legado.app.domain.model.ReviewFilter
import io.legado.app.help.CacheManager
import io.legado.app.help.http.CookieManager
import io.legado.app.model.ParagraphReviewProtocol
import io.legado.app.ui.login.SourceLoginJsExtensions
import io.legado.app.utils.NetworkUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.MessageDigest

/** Hashes the complete source/account identity without retaining credentials in sessions or logs. */
internal fun paragraphReviewSourceIdentity(source: BookSource): String {
    val key = source.getKey()
    val domain = NetworkUtils.getSubDomain(key)
    return paragraphReviewIdentityDigest(
        source.toString(), CacheManager.get("loginHeader_$key"),
        CacheManager.get("userInfo_$key"), source.getVariable(),
        CookieManager.getCookieNoSession(key), CookieManager.getSessionCookie(domain),
    )
}

private fun paragraphReviewIdentityDigest(vararg values: String?): String {
    val digest = MessageDigest.getInstance("SHA-256")
    values.forEach { value ->
        val bytes = value?.toByteArray(Charsets.UTF_8)
        digest.update((bytes?.size ?: -1).toString().toByteArray(Charsets.UTF_8))
        digest.update(0.toByte())
        if (bytes != null) digest.update(bytes)
    }
    return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
}

/**
 * Executes the opt-in paragraph protocol against a captured book/chapter, never the mutable reader.
 * DAO and evaluator injection keep source resolution testable; no Activity is retained by fetches.
 * First-page results survive repository recreation for 30 seconds, bounded by count and weight.
 */
class ParagraphReviewRepository(
    private val bookDao: BookDao,
    private val chapterDao: BookChapterDao,
    private val sourceDao: BookSourceDao,
    private val locator: ParagraphReviewLocator,
    private val logError: (Throwable) -> Unit = {
        io.legado.app.constant.AppLog.put("AppTag.ParagraphReview: ${locator.diagnosticContext("resolveContext")}", it)
    },
    private val pageCache: ParagraphReviewPageCache = ParagraphReviewPageCache.Shared,
    private val sourceIdentity: (BookSource) -> String = ::paragraphReviewSourceIdentity,
    initialContext: ParagraphReviewReaderContext? = null,
    private val isInitialContextActive: suspend () -> Boolean = { true },
    private val evaluate: (BookSource, Book, BookChapter, String, Map<String, Any>) -> String? =
        { source, book, chapter, script, arguments ->
            source.evalJS(script) {
                put("java", SourceLoginJsExtensions(null, source, BookType.text))
                put("book", book)
                put("chapter", chapter)
                arguments.forEach { (key, value) -> put(key, value) }
            }?.toString()
        },
) : ParagraphReviewGateway {
    private val initialReaderContext = java.util.concurrent.atomic.AtomicReference(initialContext)
    private val contextMutex = Mutex()
    private var resolvedLocator: ParagraphReviewLocator? = locator.takeIf { it.context != null }
    private var resolvedIdentity: String? = null

    /** Resolves lazily, sharing only within the same source/account revision; cancellation propagates. */
    suspend fun resolveContext(): ParagraphReviewLocator? = withContext(Dispatchers.IO) {
        try {
            val legacy = resolveLegacyContext()
            val identity = identityOf(legacy)
            val context = resolveContext(legacy, identity)
            checkIdentity(legacy, identity)
            context
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (changed: ReviewCardContextChangedException) {
            throw changed
        } catch (error: Exception) {
            logError(error)
            null
        }
    }

    private suspend fun resolveContext(legacy: LegacyContext, identity: String): ParagraphReviewLocator? =
        contextMutex.withLock {
            resolvedLocator?.takeIf { resolvedIdentity == null || resolvedIdentity == identity }?.let {
                resolvedIdentity = identity
                return@withLock it
            }
            resolvedLocator = null
            try {
                val context = ParagraphReviewProtocol.parseContext(
                    evaluate(legacy, CONTEXT_SCRIPT, emptyMap()) ?: return@withLock null
                ) ?: return@withLock null
                if (context.paragraphId != locator.paragraphId) return@withLock null
                // Commit only under the identity that produced the context, including retries A→B→A.
                checkIdentity(legacy, identity)
                locator.copy(context = context).also {
                    resolvedLocator = it
                    resolvedIdentity = identity
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (changed: ReviewCardContextChangedException) {
                throw changed
            } catch (error: Exception) {
                logError(error)
                null
            }
        }

    override suspend fun loadPage(page: Int, filter: ReviewFilter): ParagraphReviewPage =
        fetch(page, PAGE_SCRIPT, mapOf("__filter" to filter.wireValue))

    override suspend fun loadReplies(root: ParagraphReviewItem, page: Int): ParagraphReviewPage =
        fetch(page, REPLIES_SCRIPT, mapOf("__rootId" to root.id, "__userId" to root.userId))

    private suspend fun fetch(page: Int, script: String, arguments: Map<String, Any>): ParagraphReviewPage =
        withContext(Dispatchers.IO) {
            require(page >= 0)
            // Only the first reader request can use captured entities; auth is still hashed on every hit.
            val legacy = resolveLegacyContext(allowInitial = page == 0 && script == PAGE_SCRIPT)
            val identity = identityOf(legacy)
            val result = if (page == 0 && script == PAGE_SCRIPT) {
                var evaluated = false
                val key = paragraphReviewIdentityDigest(
                    identity, locator.paragraphId, locator.context?.toString(), arguments["__filter"]?.toString(),
                )
                val result = pageCache.getOrLoad(key) {
                    evaluated = true
                    load(legacy, identity, page, script, arguments)
                }
                if (!evaluated && BuildConfig.DEBUG) Log.d(TAG, "page cache reuse")
                result
            } else {
                load(legacy, identity, page, script, arguments)
            }
            // Cache hits and shared-flight waiters must validate their own current account too.
            checkIdentity(legacy, identity)
            result
        }

    private suspend fun checkIdentity(legacy: LegacyContext, expected: String) {
        currentCoroutineContext().ensureActive()
        if (identityOf(legacy) != expected) throw ReviewCardContextChangedException()
        val currentSource = sourceDao.getBookSource(locator.sourceUrl)
        currentCoroutineContext().ensureActive()
        // BookSource.equals only compares URL; toString is also the source component of identityOf.
        val sourceUnchanged = if (legacy.sourcePersisted) {
            currentSource?.bookSourceUrl == locator.sourceUrl &&
                currentSource.toString() == legacy.source.toString()
        } else {
            // A reader snapshot may be the only source of truth for an unsaved book/source pair.
            // Once this request observed no persisted source, a later row is a different revision.
            currentSource == null
        }
        if (!sourceUnchanged) throw ReviewCardContextChangedException()
    }

    private suspend fun load(
        legacy: LegacyContext,
        identity: String,
        page: Int,
        script: String,
        arguments: Map<String, Any>,
    ): ParagraphReviewPage {
        val context = checkNotNull(resolveContext(legacy, identity)?.context) { "Paragraph review context unavailable" }
        checkIdentity(legacy, identity)
        val json = evaluate(legacy, script, arguments + mapOf(
            "__bookId" to context.bookId,
            "__chapterId" to context.chapterId,
            "__page" to page,
        )) ?: error("Paragraph reviews unavailable")
        val result = ParagraphReviewProtocol.parsePage(json, page)
        // Reject before the page-cache producer can retain a response from a changed account.
        checkIdentity(legacy, identity)
        return result
    }

    /**
     * Resolved entities stay in the caller, never the page cache. Only an explicit first-reader
     * snapshot may start without a persisted source; its book/chapter also need not be saved yet.
     * Source existence is captured per request so deletion or creation cannot validate a late page.
     */
    private data class LegacyContext(
        val source: BookSource,
        val book: Book,
        val chapter: BookChapter,
        val sourcePersisted: Boolean = true,
    )

    private suspend fun resolveLegacyContext(allowInitial: Boolean = false): LegacyContext {
        val captured = if (allowInitial) initialReaderContext.getAndSet(null) else null
        if (captured != null && isInitialContextActive()) {
            val source = captured.source
            val book = captured.book
            val chapter = captured.chapter
            check(book.bookUrl == locator.bookUrl && book.origin == locator.sourceUrl) { "Book source changed" }
            check(chapter.bookUrl == locator.bookUrl && chapter.url == locator.chapterUrl &&
                chapter.index == locator.chapterIndex) { "Chapter changed" }
            check(source.bookSourceUrl == locator.sourceUrl) { "Source changed" }
            val persistedSource = sourceDao.getBookSource(locator.sourceUrl)
            if (persistedSource != null && persistedSource.toString() != source.toString()) {
                throw ReviewCardContextChangedException()
            }
            return LegacyContext(source, book, chapter, sourcePersisted = persistedSource != null)
        }
        val book = checkNotNull(bookDao.getBook(locator.bookUrl)) { "Book unavailable" }
        check(book.origin == locator.sourceUrl && book.bookUrl == locator.bookUrl) { "Book source changed" }
        val chapter = checkNotNull(chapterDao.getChapter(locator.bookUrl, locator.chapterIndex)) { "Chapter unavailable" }
        check(chapter.url == locator.chapterUrl && chapter.bookUrl == locator.bookUrl &&
            chapter.index == locator.chapterIndex) { "Chapter changed" }
        val source = checkNotNull(sourceDao.getBookSource(locator.sourceUrl)) { "Source unavailable" }
        check(source.bookSourceUrl == locator.sourceUrl) { "Source changed" }
        return LegacyContext(source, book, chapter)
    }

    private fun identityOf(legacy: LegacyContext): String = paragraphReviewIdentityDigest(
        locator.sourceUrl, locator.bookUrl, locator.chapterUrl, locator.chapterIndex.toString(),
        legacy.book.name, legacy.book.author, legacy.book.variable,
        legacy.chapter.title, legacy.chapter.variable, sourceIdentity(legacy.source),
    )

    private suspend fun evaluate(legacy: LegacyContext, script: String, arguments: Map<String, Any>): String? {
        currentCoroutineContext().ensureActive()
        if (script == PAGE_SCRIPT && BuildConfig.DEBUG) Log.d(TAG, "page evaluation")
        val (source, book, chapter) = legacy
        return runScriptWithContext {
            evaluate(source, book, chapter, script, arguments + ("__paragraphId" to locator.paragraphId))
        }.also { currentCoroutineContext().ensureActive() }
    }

    private companion object {
        const val TAG = "AppTag.ParagraphReview"

        const val CONTEXT_SCRIPT = """
            typeof getNativeParagraphReviewContext === 'function' &&
            typeof getNativeParagraphReviews === 'function' &&
            typeof getNativeParagraphReplies === 'function'
                ? getNativeParagraphReviewContext(__paragraphId) : null
        """
        const val PAGE_SCRIPT = "getNativeParagraphReviews(__bookId, __chapterId, __paragraphId, __page, __filter)"
        const val REPLIES_SCRIPT = "getNativeParagraphReplies(__bookId, __chapterId, __paragraphId, __rootId, __page, __userId)"
    }
}
