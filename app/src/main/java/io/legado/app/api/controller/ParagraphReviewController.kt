package io.legado.app.api.controller

import android.webkit.JavascriptInterface
import androidx.annotation.Keep
import com.script.rhino.runScriptWithContext
import io.legado.app.api.ReturnData
import io.legado.app.constant.BookType
import io.legado.app.data.appDb
import io.legado.app.data.dao.BookChapterDao
import io.legado.app.data.dao.BookDao
import io.legado.app.data.dao.BookSourceDao
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.repository.ParagraphReviewRepository
import io.legado.app.data.repository.paragraphReviewSourceIdentity
import io.legado.app.domain.gateway.ParagraphReviewGateway
import io.legado.app.domain.model.ParagraphReviewItem
import io.legado.app.domain.model.ParagraphReviewLocator
import io.legado.app.domain.model.ParagraphReviewPage
import io.legado.app.domain.model.ReviewFilter
import io.legado.app.ui.rss.read.RssJsExtensions
import io.legado.app.utils.GSON
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.net.URI
import java.util.UUID

/** The embedded Web API delegates to the same domain gateways as Android paragraph review. */
object ParagraphReviewController {
    private val api by lazy { ParagraphReviewApi(appDb.bookDao, appDb.bookChapterDao, appDb.bookSourceDao) }

    suspend fun load(body: String?): ReturnData = api.load(body)
}

/** Kept separate so controller behavior can be exercised with injected DAOs and gateways. */
internal class ParagraphReviewApi(
    private val bookDao: BookDao,
    private val chapterDao: BookChapterDao,
    private val sourceDao: BookSourceDao,
    private val gatewayFactory: (ParagraphReviewLocator) -> ParagraphReviewGateway = { locator ->
        ParagraphReviewRepository(bookDao, chapterDao, sourceDao, locator)
    },
    private val supportsNativeProtocol: (BookSource) -> Boolean = { source ->
        source.evalJS(NATIVE_CAPABILITY_SCRIPT)?.toString() == "true"
    },
    private val captureLegacy: ((BookSource, Book, BookChapter, String) -> LegacyReviewFrame)? = null,
    private val sourceIdentity: (BookSource) -> String = ::paragraphReviewSourceIdentity,
) {
    @Keep
    private data class Request(
        val bookUrl: String = "",
        val chapterIndex: Int = -1,
        val paragraphId: String = "",
        val page: Int = 0,
        val filter: String = "all",
        val rootId: String = "",
        val sessionId: String = "",
    )

    private enum class Mode { NATIVE, LEGACY }

    private data class Session(
        val locator: ParagraphReviewLocator,
        val mode: Mode,
        val gateway: ParagraphReviewGateway?,
        var touched: Long,
        val identity: String,
        val roots: MutableMap<ReviewFilter, LinkedHashMap<String, ParagraphReviewItem>> = mutableMapOf(),
        val mutex: Mutex = Mutex(),
        val legacy: LegacyReviewFrame? = null,
        val id: String = UUID.randomUUID().toString(),
        var leases: Int = 1,
    )

    private val sessions = linkedMapOf<String, Session>()

    /** Client input is limited to a validated locator, filter, page, and opaque server session token. */
    suspend fun load(body: String?): ReturnData {
        val result = ReturnData()
        try {
            val request = GSON.fromJson(body, Request::class.java) ?: error("段评参数为空")
            require(request.bookUrl.isNotBlank() && request.bookUrl.length <= MAX_BOOK_URL) { "书籍地址无效" }
            require(request.chapterIndex >= 0) { "章节编号无效" }
            require(PARAGRAPH_ID.matches(request.paragraphId)) { "段落编号无效" }
            require(request.page in 0..MAX_PAGE) { "页码无效" }
            val filter = ReviewFilter.entries.firstOrNull { it.wireValue == request.filter }
                ?: error("段评分类无效")
            require(request.rootId.length <= MAX_ROOT_ID) { "回复编号无效" }

            val book = checkNotNull(bookDao.getBook(request.bookUrl)) { "书籍不存在" }
            check(book.bookUrl == request.bookUrl) { "书籍归属无效" }
            val chapter = checkNotNull(chapterDao.getChapter(book.bookUrl, request.chapterIndex)) { "章节不存在" }
            check(chapter.bookUrl == book.bookUrl && chapter.index == request.chapterIndex) { "章节归属无效" }
            val source = sourceDao.getBookSource(book.origin) ?: run {
                invalidateSession(request.sessionId)
                error("书源不存在")
            }
            if (source.bookSourceUrl != book.origin) {
                invalidateSession(request.sessionId)
                error("书源归属无效")
            }
            val identity = sourceIdentity(source)
            val locator = ParagraphReviewLocator(book.bookUrl, book.origin, chapter.url, chapter.index, request.paragraphId)
            val session = resolveSession(request, locator, source, book, chapter, identity)
            try {
                currentCoroutineContext().ensureActive()
                return session.mutex.withLock {
                    currentCoroutineContext().ensureActive()
                    verifySessionIdentity(session, identity)
                    val responseData = if (session.mode == Mode.LEGACY) {
                        check(request.page == 0 && request.rootId.isBlank()) { "旧版段评页面不支持分页" }
                        currentCoroutineContext().ensureActive()
                        ReviewResponse(mode = "legacy", sessionId = session.id, legacy = session.legacy)
                    } else {
                        val gateway = checkNotNull(session.gateway)
                        val page = if (request.rootId.isBlank()) {
                            val loaded = gateway.loadPage(request.page, filter)
                            currentCoroutineContext().ensureActive()
                            loaded.also {
                                val roots = session.roots.getOrPut(filter) { linkedMapOf() }
                                if (request.page == 0) roots.clear()
                                it.items.forEach { item ->
                                    roots[item.id] = ParagraphReviewItem(id = item.id, userId = item.userId)
                                }
                                while (roots.size > MAX_ROOTS) roots.remove(roots.keys.first())
                            }
                        } else {
                            val root = checkNotNull(session.roots[filter]?.get(request.rootId)) {
                                "请重新加载段评后再展开回复"
                            }
                            gateway.loadReplies(root, request.page).also {
                                currentCoroutineContext().ensureActive()
                            }
                        }
                        currentCoroutineContext().ensureActive()
                        page.toResponse(session.id)
                    }
                    currentCoroutineContext().ensureActive()
                    verifySessionIdentity(session, identity)
                    currentCoroutineContext().ensureActive()
                    result.setData(responseData)
                    result
                }
            } finally {
                releaseSession(session)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return result.setErrorMsg(error.localizedMessage ?: "段评加载失败")
        }
    }

    private suspend fun resolveSession(
        request: Request,
        locator: ParagraphReviewLocator,
        source: BookSource,
        book: Book,
        chapter: BookChapter,
        identity: String,
    ): Session {
        currentCoroutineContext().ensureActive()
        if (request.sessionId.isNotBlank()) {
            require(SESSION_ID.matches(request.sessionId)) { "段评会话无效" }
            return synchronized(sessions) {
                pruneSessions()
                val session = checkNotNull(sessions[request.sessionId]) { "段评会话已过期，请重新加载" }
                check(session.locator == locator) { "段评会话与当前书籍章节不匹配" }
                if (session.identity != identity) {
                    sessions.remove(session.id)
                    error("段评会话身份已变更，请重新加载")
                }
                session.leases++
                session
            }
        }
        require(request.page == 0 && request.rootId.isBlank()) { "请先加载段评第一页" }
        checkCurrentIdentity(locator, identity)
        currentCoroutineContext().ensureActive()
        val native = runScriptWithContext { supportsNativeProtocol(source) }
        currentCoroutineContext().ensureActive()
        checkCurrentIdentity(locator, identity)
        if (!native) {
            val frame = captureLegacy?.invoke(source, book, chapter, locator.paragraphId)
                ?: captureLegacyShowBrowser(source, book, chapter, locator.paragraphId)
            currentCoroutineContext().ensureActive()
            checkCurrentIdentity(locator, identity)
            return addSession(Session(
                locator, Mode.LEGACY, null, System.currentTimeMillis(), identity, legacy = frame,
            ))
        }
        currentCoroutineContext().ensureActive()
        checkCurrentIdentity(locator, identity)
        return addSession(Session(
            locator, Mode.NATIVE, gatewayFactory(locator), System.currentTimeMillis(), identity,
        ))
    }

    private fun checkCurrentIdentity(locator: ParagraphReviewLocator, expected: String) {
        val source = sourceDao.getBookSource(locator.sourceUrl)
        check(source != null && source.bookSourceUrl == locator.sourceUrl && sourceIdentity(source) == expected) {
            "段评会话身份已变更，请重新加载"
        }
    }

    private fun invalidateSession(id: String) = synchronized(sessions) {
        sessions.remove(id)
        Unit
    }

    private fun verifySessionIdentity(session: Session, expected: String) {
        val source = sourceDao.getBookSource(session.locator.sourceUrl)
        val current = source?.takeIf { it.bookSourceUrl == session.locator.sourceUrl }?.let(sourceIdentity)
        synchronized(sessions) {
            // An in-flight waiter must not revive a token another request has invalidated.
            if (sessions[session.id] !== session || current != session.identity || current != expected) {
                sessions.remove(session.id)
                error("段评会话身份已变更，请重新加载")
            }
        }
    }

    private fun addSession(session: Session): Session = synchronized(sessions) {
        pruneSessions()
        if (sessions.size >= MAX_SESSIONS) {
            val idleId = sessions.entries.firstOrNull { it.value.leases == 0 }?.key
                ?: error("段评服务繁忙，请稍后重试")
            sessions.remove(idleId)
        }
        sessions[session.id] = session
        session
    }

    private fun releaseSession(session: Session) = synchronized(sessions) {
        session.leases = (session.leases - 1).coerceAtLeast(0)
        session.touched = System.currentTimeMillis()
    }

    private fun pruneSessions() {
        val threshold = System.currentTimeMillis() - SESSION_TTL_MS
        val expired = sessions.filterValues { it.leases == 0 && it.touched < threshold }.keys
        expired.forEach(sessions::remove)
    }

    private fun ParagraphReviewPage.toResponse(sessionId: String) = ReviewResponse(
        mode = "native", sessionId = sessionId, items = items, page = page,
        hasMore = hasMore, pageKey = pageKey, quote = quote, total = total,
        audioCount = audioCount, imageCount = imageCount,
    )

    private suspend fun captureLegacyShowBrowser(
        source: BookSource,
        book: Book,
        chapter: BookChapter,
        paragraphId: String,
    ): LegacyReviewFrame {
        val capture = LegacyReviewCapture(source)
        // Deliberately invoke only this server-constructed call with a validated numeric paragraph id.
        val fixedCall = "showBrowser($paragraphId)"
        runScriptWithContext {
            source.evalJS(fixedCall) {
                put("java", capture)
                put("book", book)
                put("chapter", chapter)
                put("result", "")
            }
        }
        val rawUrl = capture.url?.takeIf(String::isNotBlank)
        val url = rawUrl?.let(::safeHttpUrl)
        val html = capture.html?.takeIf(String::isNotBlank)
        check(html != null || url != null) { "旧段评书源未生成可显示页面" }
        check((html?.length ?: 0) <= MAX_LEGACY_HTML) { "旧段评页面过大" }
        val baseUrl = rawUrl?.let(::safeHttpUrl) ?: safeHttpUrl(source.getKey())
        return LegacyReviewFrame(html = html, url = url, baseUrl = baseUrl)
    }

    private fun safeHttpUrl(raw: String): String? = runCatching {
        if (raw.length > MAX_LEGACY_URL || raw.any(Char::isISOControl)) return null
        val uri = URI(raw)
        raw.takeIf {
            (uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) &&
                !uri.host.isNullOrBlank() && uri.rawUserInfo == null
        }
    }.getOrNull()

    @Keep
    private data class ReviewResponse(
        val mode: String,
        val sessionId: String,
        val items: List<ParagraphReviewItem> = emptyList(),
        val page: Int = 0,
        val hasMore: Boolean = false,
        val pageKey: String = "",
        val quote: String = "",
        val total: Long? = null,
        val audioCount: Long? = null,
        val imageCount: Long? = null,
        val legacy: LegacyReviewFrame? = null,
    )

    private companion object {
        const val MAX_PAGE = 10_000
        const val MAX_ROOTS = 500
        const val MAX_SESSIONS = 16
        const val SESSION_TTL_MS = 5 * 60 * 1000L
        const val MAX_BOOK_URL = 8_192
        const val MAX_ROOT_ID = 128
        const val MAX_LEGACY_HTML = 2_000_000
        const val MAX_LEGACY_URL = 8_192
        val PARAGRAPH_ID = Regex("-10|0|[1-9][0-9]{0,23}")
        val SESSION_ID = Regex("[0-9a-fA-F-]{36}")
        const val NATIVE_CAPABILITY_SCRIPT = "typeof getNativeParagraphReviewContext === 'function' && " +
            "typeof getNativeParagraphReviews === 'function' && " +
            "typeof getNativeParagraphReplies === 'function'"
    }
}

/** Result container intentionally omits the Android dialog's preload script and config. */
@Keep
internal data class LegacyReviewFrame(val html: String?, val url: String?, val baseUrl: String?)

/** Runs only inside the captured source evaluation; no UI activity or dialog is started. */
@Keep
internal class LegacyReviewCapture(source: BookSource) : RssJsExtensions(null, source, BookType.text) {
    var url: String? = null
        private set
    var html: String? = null
        private set

    @JavascriptInterface
    @JvmOverloads
    fun showBrowser(url: String, html: String? = null, preloadJs: String? = null, config: String? = null) {
        this.url = url.take(MAX_LEGACY_URL)
        this.html = html?.take(MAX_LEGACY_HTML + 1)
        // preloadJs/config may contain executable client source or application credentials.
    }

    private companion object {
        const val MAX_LEGACY_HTML = 2_000_000
        const val MAX_LEGACY_URL = 8_192
    }
}
