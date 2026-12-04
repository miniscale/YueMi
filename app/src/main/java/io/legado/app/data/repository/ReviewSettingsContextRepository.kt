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

/**
 * 为段评设置导航校验本地书籍、章节与书源归属，不发起网络请求。
 * 记录已删除或改属其他书源时不提供上下文，避免设置页继续暴露过期的书源操作。
 */
class ReviewSettingsContextRepository(
    private val books: BookDao,
    private val chapters: BookChapterDao,
    private val sources: BookSourceDao,
    private val fingerprint: (BookSource, String, String) -> String =
        { source, book, chapter -> CardReviewGatewayFactory.sourceAuthFingerprint(source, book, chapter) },
) : ReviewSettingsContextGateway {
    /**
     * 以完整定位重新读取实体并生成规则输入摘要；无效定位或任一归属校验失败返回 null。
     * 诊断只读取相同鉴权摘要下的最近结果，常规阅读进度变化不会改变规则输入摘要。
     */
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
        // 打开样式页也会触发暂停并保存进度；这里只纳入规则输入，
        // 避免时间戳、阅读进度、readConfig 或书架排序变化导致段评重新加载。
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
