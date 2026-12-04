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

/**
 * 为阅读器与草稿测试组装章节级卡片规则网关，规则执行使用独立实体副本。
 * 此处不保存或重载用于执行的书源快照；仍会查询已保存书源的修订摘要，以拒绝过期结果。
 */
object CardReviewGatewayFactory {
    /**
     * 生成阅读器发布结果与私有草稿恢复共用的鉴权摘要；涉及数据库和缓存读取，应在 IO 线程调用。
     * 不执行请求头 JS，但会纳入已缓存的登录头、用户信息、书源变量及相关域的 Cookie。
     * 调用方需额外传入书籍、章节等 URL，因为它们可能与书源地址分属不同域。
     * 仅返回摘要，本方法不记录登录信息或 Cookie 原文。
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
        values += io.legado.app.help.http.CookieStore.authenticationFingerprint()
        domains.forEach { domain ->
            values += domain
            // 域名仅作为来源标识，不再将其用于缺失协议/路径的 Cookie 查询。
        }
        return ReviewCardAuthFingerprint.hash(*values.toTypedArray())
    }

    /**
     * 在 IO 线程读取已保存书源的修订摘要；响应时间、权重和排序不参与修订判断。
     * 与 Cookie 摘要分开校验，使卡片回退到正文时也不能掩盖书源规则已被编辑的事实。
     */
    fun sourceRevisionFingerprint(source: BookSource): String =
        ReviewCardSourceRevision.fingerprint(source.bookSourceUrl) { key ->
            appDb.bookSourceDao.getBookSource(key)?.let { current ->
                GSON.toJson(current.copy(respondTime = 0L, weight = 0, customOrder = 0))
            }
        }

    /**
     * 显式章节测试与卡片附加请求共用的限量传输，返回响应正文及重定向后的基准 URL。
     * [requestTimeoutMillis] 非空时必须为正数，并收紧 HTTP 调用与响应读取的超时上限；总期限由调用层控制。
     * 在解码为字符串前限制响应字节数，取消时中止网络调用，响应体由读取所在的 use 块关闭。
     */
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
                    // 取消只中止传输，避免与读取线程争抢关闭响应体；关闭统一由外层 use 完成。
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

    /**
     * 在 IO 线程捕获实体快照及鉴权状态，返回供阅读器或草稿测试使用的网关。
     * 每次加载都重新反序列化实体，避免规则变量在并发请求之间串用；加载前后均核对鉴权摘要。
     * [requestTimeoutMillis] 为可选附加请求的期限，非空时必须为正数。
     */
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
                // 同一草稿也可能并发测试；每次调用都使用独立的规则变量与实体。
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

