package io.legado.app.data.repository

import android.util.AtomicFile
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.domain.gateway.ReviewCardDraftGateway
import io.legado.app.domain.gateway.ReviewCardDraftStorage
import io.legado.app.domain.gateway.ReviewCardTestChapter
import io.legado.app.domain.model.ReviewCardResult
import io.legado.app.domain.model.ReviewCardRules
import io.legado.app.domain.model.ReviewCardSavedDraft
import io.legado.app.model.ReaderReviewCards
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.book.isAudio
import io.legado.app.help.book.isVideo
import io.legado.app.help.config.AppConfig
import io.legado.app.model.analyzeRule.AnalyzeRule
import io.legado.app.model.analyzeRule.AnalyzeRule.Companion.setChapter
import io.legado.app.model.analyzeRule.AnalyzeRule.Companion.setCoroutineContext
import io.legado.app.utils.GSON
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/**
 * Test-only composition root. It captures the unsaved source, shares the live bounded transport,
 * and owns a source-keyed no-backup recovery file. There is deliberately no DAO/save-source path.
 */
class ReviewCardDraftRepository(source: BookSource, privateDirectory: File) : ReviewCardDraftGateway, ReviewCardDraftStorage {
    private val currentSnapshot = GSON.toJson(source)
    @Volatile private var snapshot = currentSnapshot
    private val sourceKey = source.bookSourceUrl
    private data class RequestContext(val sourceJson: String, val rules: ReviewCardRules,
        val chapter: ReviewCardTestChapter) {
        fun fingerprint(): String = CardReviewGatewayFactory.sourceAuthFingerprint(
            GSON.fromJson(sourceJson, BookSource::class.java), chapter.bookUrl, chapter.chapterUrl, rules.chapterUrl)
    }
    @Volatile private var boundContext = RequestContext(currentSnapshot, ReviewCardRules(), ReviewCardTestChapter())
    @Volatile private var boundAuth = ""
    @Volatile private var lastRequest: RequestContext? = null
    private val file = AtomicFile(File(privateDirectory, MessageDigest.getInstance("SHA-256")
        .digest(sourceKey.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) } + ".json"))
    private val store = ReviewCardDraftStore(sourceKey,
        read = {
            if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) null else
                file.openRead().use { input ->
                    val buffer = java.io.ByteArrayOutputStream()
                    val block = ByteArray(8192)
                    while (true) {
                        val count = input.read(block, 0, minOf(block.size, ReviewCardDraftStore.MAX_BYTES + 1 - buffer.size()))
                        if (count < 0) break
                        buffer.write(block, 0, count)
                        require(buffer.size() <= ReviewCardDraftStore.MAX_BYTES)
                    }
                    buffer.toString(Charsets.UTF_8.name())
                }
        },
        write = { raw ->
            check(privateDirectory.isDirectory || privateDirectory.mkdirs())
            val output = file.startWrite()
            try { output.write(raw.toByteArray(Charsets.UTF_8)); file.finishWrite(output) }
            catch (error: Exception) { file.failWrite(output); throw error }
        },
        delete = { file.delete() },
    )

    override suspend fun restore(): ReviewCardSavedDraft? = withContext(Dispatchers.IO) {
        val saved = store.restore()
        if (saved == null) {
            boundAuth = boundContext.fingerprint()
            return@withContext null
        }
        val restored = GSON.fromJson(saved.source, BookSource::class.java)
        require(restored.bookSourceUrl == sourceKey)
        snapshot = saved.source
        boundContext = RequestContext(snapshot, saved.draft.rules, saved.draft.chapter)
        boundAuth = saved.authFingerprint
        saved.draft.copy(sourceChanged = saved.source != currentSnapshot ||
            boundAuth.isBlank() || boundAuth != boundContext.fingerprint())
    }

    override suspend fun save(draft: ReviewCardSavedDraft) = withContext(Dispatchers.IO) {
        // A keep operation is still allowed after an account switch, but never trusts the new account.
        val sameAccount = boundAuth.isNotBlank() && boundAuth == boundContext.fingerprint()
        val fingerprint = if (sameAccount && !draft.sourceChanged)
            RequestContext(snapshot, draft.rules, draft.chapter).fingerprint() else ""
        store.save(snapshot, draft, fingerprint)
    }

    override suspend fun clear() = withContext(Dispatchers.IO) { store.clear() }

    override suspend fun useCurrentSource() = withContext(Dispatchers.IO) {
        snapshot = currentSnapshot
        boundContext = boundContext.copy(sourceJson = currentSnapshot)
        boundAuth = boundContext.fingerprint()
        lastRequest = null
    }

    override suspend fun isCurrent(result: ReviewCardResult): Boolean = withContext(Dispatchers.IO) {
        val request = lastRequest ?: return@withContext false
        result.contextFingerprint.isNotBlank() && boundAuth == boundContext.fingerprint() &&
            result.contextFingerprint == request.fingerprint()
    }

    override suspend fun test(identity: String, rules: ReviewCardRules, chapter: ReviewCardTestChapter): ReviewCardResult =
        withContext(Dispatchers.IO) {
            val boundGuard = ReviewCardAuthGuard(boundAuth) { boundContext.fingerprint() }
            boundGuard.checkCurrent()
            val requestContext = RequestContext(snapshot, rules.copy(types = rules.types.toMap()), chapter.copy())
            val expected = requestContext.fingerprint()
            val requestGuard = ReviewCardAuthGuard(expected, requestContext::fingerprint)
            lastRequest = requestContext
            boundGuard.run { requestGuard.run {
            val source = GSON.fromJson(requestContext.sourceJson, BookSource::class.java)
            val book = Book(bookUrl = chapter.bookUrl, origin = source.bookSourceUrl, name = chapter.bookName,
                totalChapterNum = chapter.chapterCount, durChapterIndex = chapter.chapterIndex)
            val bookChapter = BookChapter(url = chapter.chapterUrl, bookUrl = chapter.bookUrl,
                baseUrl = chapter.chapterUrl, title = chapter.chapterName, index = chapter.chapterIndex)
            val context = currentCoroutineContext()
            ReviewCardDraftLoader(
                fetch = { url -> CardReviewGatewayFactory.fetchResponse(url, chapter.chapterUrl, source, book, bookChapter) },
                parseBody = { response, _ ->
                    val contentRule = source.ruleContent?.content.orEmpty()
                    require(contentRule.isNotBlank()) { "missing_content_rule" }
                    val analyzeRule = AnalyzeRule(book, source).setChapter(bookChapter).setCoroutineContext(context)
                        .setContent(response.body, response.baseUrl)
                    val redirectUrl = analyzeRule.setRedirectUrl(response.baseUrl)
                    val content = ReviewCardChapterNormalizer.normalize(
                        redirectUrl = redirectUrl, isText = !book.isAudio && !book.isVideo,
                        keepBlankLine = AppConfig.keepBlankLine, adaptSpecialStyle = AppConfig.adaptSpecialStyle,
                        extract = { unescape -> analyzeRule.getString(contentRule, unescape = unescape) },
                    )
                    val processed = ContentProcessor.get(book.name, book.origin)
                        .getContent(book, bookChapter, content, includeTitle = false)
                    val body = ReaderReviewCards.snapshot(processed.textList)
                    ReviewCardDraftLoader.Body(body.paragraphCount, body.existing)
                },
                loadCards = { request -> CardReviewGatewayFactory.create(source, book, bookChapter).load(request) },
            ).test(identity, rules, chapter).copy(contextFingerprint = expected)
            } }
        }
}
