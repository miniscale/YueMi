package io.legado.app.data.repository

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import com.script.rhino.runScriptWithContext
import io.legado.app.constant.BookType
import io.legado.app.model.ParagraphReviewCapability
import io.legado.app.ui.login.SourceLoginJsExtensions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 面板开始组合界面前，从当前阅读器捕获的一次性请求输入。
 * 复制实体，避免阅读器切章或书源脚本修改对象后让本次请求指向其他内容。
 * Repository 仅在首次允许使用快照的首页请求中将其取走；共享分页缓存不会持有这些实体。
 */
class ParagraphReviewReaderContext(source: BookSource, book: Book, chapter: BookChapter) {
    internal val source = source.copy()
    internal val book = book.copy()
    internal val chapter = chapter.copy()

    /** 在 IO 线程执行共享的段评上下文能力检查，供创建原生界面前判断协议是否可用。 */
    internal suspend fun evaluateNativeCapability(paragraphId: String): String? = withContext(Dispatchers.IO) {
        runScriptWithContext {
            source.evalJS(ParagraphReviewCapability.CONTEXT_SCRIPT) {
                put("java", SourceLoginJsExtensions(null, source, BookType.text))
                put("book", book)
                put("chapter", chapter)
                put("__paragraphId", paragraphId)
            }?.toString()
        }
    }
}
