package io.legado.app.data.repository

import com.script.rhino.runScriptWithContext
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
import io.legado.app.model.ParagraphReviewProtocol
import io.legado.app.model.ParagraphReviewCapability
import io.legado.app.ui.login.SourceLoginJsExtensions
import io.legado.app.utils.DebugLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.MessageDigest

/** 对完整书源与账号状态计算摘要，避免在会话或日志中保留凭据原文。 */
internal fun paragraphReviewSourceIdentity(source: BookSource): String {
    val key = source.getKey()
    return paragraphReviewIdentityDigest(
        source.toString(), CacheManager.get("loginHeader_$key"),
        CacheManager.get("userInfo_$key"), source.getVariable(),
        io.legado.app.help.http.CookieStore.authenticationFingerprint(),
    )
}

private fun paragraphReviewIdentityDigest(vararg values: String?): String {
    val digest = MessageDigest.getInstance("SHA-256")
    values.forEach { value ->
        val bytes = value?.toByteArray(Charsets.UTF_8)
        // 长度前缀区分相邻字段的拼接边界，-1 与 0 分别表示 null 和空字符串。
        digest.update((bytes?.size ?: -1).toString().toByteArray(Charsets.UTF_8))
        digest.update(0.toByte())
        if (bytes != null) digest.update(bytes)
    }
    return paragraphReviewDigestHex(digest.digest())
}

/** 指纹在单次打开中会反复校验，直接编码避免为每个字节创建格式化器。 */
internal fun paragraphReviewDigestHex(bytes: ByteArray): String = buildString(bytes.size * 2) {
    val digits = "0123456789abcdef"
    bytes.forEach { byte ->
        val value = byte.toInt() and 0xff
        append(digits[value ushr 4])
        append(digits[value and 0x0f])
    }
}

/**
 * 使用捕获的书籍与章节执行书源主动启用的段评协议，不读取可变的当前阅读器状态。
 * DAO 和脚本求值器均可注入，以便单独测试书源解析；请求过程不持有 Activity。
 * 默认共享缓存中的首页结果可跨 Repository 实例复用 30 秒，并同时受条目数与权重上限约束。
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

    /** 延迟解析段评上下文，仅复用相同书源与账号版本的结果；协程取消会继续向上传播。 */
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
                val context = ParagraphReviewCapability.parseContext(
                    locator.paragraphId, evaluate(legacy, CONTEXT_SCRIPT, emptyMap())
                ) ?: return@withLock null
                // 仅在生成上下文的身份仍有效时提交，避免 A→B→A 重试期间写入过期结果。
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

    /** 加载指定分类的零基页码；仅首页参与跨实例缓存，后续页重新执行书源脚本。 */
    override suspend fun loadPage(page: Int, filter: ReviewFilter): ParagraphReviewPage =
        fetch(page, PAGE_SCRIPT, mapOf("__filter" to filter.wireValue))

    /** 按根评论的 id 与 userId 加载零基回复页，不复用首页缓存。 */
    override suspend fun loadReplies(root: ParagraphReviewItem, page: Int): ParagraphReviewPage =
        fetch(page, REPLIES_SCRIPT, mapOf("__rootId" to root.id, "__userId" to root.userId))

    private suspend fun fetch(page: Int, script: String, arguments: Map<String, Any>): ParagraphReviewPage {
        require(page >= 0)
        currentCoroutineContext().ensureActive()
        val firstPage = page == 0 && script == PAGE_SCRIPT
        // 阅读器从主线程发起首屏，趁此时确认弱引用宿主，避免切到 IO 后再排队等待弹窗布局。
        // 先取走再检查，失效的快照也不能留给下一次请求。
        val captured = if (firstPage) initialReaderContext.getAndSet(null)?.takeIf {
            isInitialContextActive()
        } else null
        return withContext(Dispatchers.IO) {
            val legacy = resolveLegacyContext(captured)
            val identity = identityOf(legacy)
            val result = if (firstPage) {
                var evaluated = false
                val key = paragraphReviewIdentityDigest(
                    identity, locator.paragraphId, locator.context?.toString(), arguments["__filter"]?.toString(),
                )
                val result = pageCache.getOrLoad(key) {
                    evaluated = true
                    load(legacy, identity, page, script, arguments)
                }
                if (!evaluated) DebugLog.d(TAG, "page cache reuse")
                result
            } else {
                load(legacy, identity, page, script, arguments)
            }
            // 缓存命中与共享加载的等待者也必须分别确认当前账号身份未变化。
            checkIdentity(legacy, identity)
            result
        }
    }

    private suspend fun checkIdentity(legacy: LegacyContext, expected: String) {
        currentCoroutineContext().ensureActive()
        if (identityOf(legacy) != expected) throw ReviewCardContextChangedException()
        val currentSource = sourceDao.getBookSource(locator.sourceUrl)
        currentCoroutineContext().ensureActive()
        // BookSource.equals 只比较 URL；identityOf 还使用 toString 表示书源配置内容。
        val sourceUnchanged = if (legacy.sourcePersisted) {
            currentSource?.bookSourceUrl == locator.sourceUrl &&
                currentSource.toString() == legacy.source.toString()
        } else {
            // 尚未保存的书籍或书源可能只能从阅读器快照取得；若本次观察到数据库无书源，之后出现记录即视为新版本。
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
        // 在分页缓存生产者保存结果前拒绝身份已变化的响应，避免污染共享缓存。
        checkIdentity(legacy, identity)
        return result
    }

    /**
     * 已解析实体只保留在当前调用中，不进入分页缓存。只有显式提供的首次阅读器快照允许在书源未持久化时开始，
     * 且该快照中的书籍与章节也可以尚未保存。每次请求都会记录书源是否存在，避免之后的新增或删除使迟到页面误通过校验。
     */
    private data class LegacyContext(
        val source: BookSource,
        val book: Book,
        val chapter: BookChapter,
        val sourcePersisted: Boolean = true,
    )

    /** 优先消费仍属于当前阅读会话的一次性快照，否则按定位从数据库重新取实体并校验归属。 */
    private fun resolveLegacyContext(captured: ParagraphReviewReaderContext? = null): LegacyContext {
        if (captured != null) {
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
        if (script == PAGE_SCRIPT) DebugLog.d(TAG, "page evaluation")
        val (source, book, chapter) = legacy
        return runScriptWithContext {
            evaluate(source, book, chapter, script, arguments + ("__paragraphId" to locator.paragraphId))
        }.also { currentCoroutineContext().ensureActive() }
    }

    private companion object {
        const val TAG = "AppTag.ParagraphReview"

        const val CONTEXT_SCRIPT = ParagraphReviewCapability.CONTEXT_SCRIPT
        const val PAGE_SCRIPT = "getNativeParagraphReviews(__bookId, __chapterId, __paragraphId, __page, __filter)"
        const val REPLIES_SCRIPT = "getNativeParagraphReplies(__bookId, __chapterId, __paragraphId, __rootId, __page, __userId)"
    }
}
