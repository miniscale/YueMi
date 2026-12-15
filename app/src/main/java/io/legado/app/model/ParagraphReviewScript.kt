package io.legado.app.model

import io.legado.app.constant.BookType
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.ui.login.SourceLoginJsExtensions

/** 沿用旧书源可见的方法和刷新事件，不绑定登录窗口或回调。 */
internal fun paragraphScriptBridge(source: BookSource) =
    SourceLoginJsExtensions(null, source, BookType.text)

/** 能力探测和分页请求共享绑定，调用方负责提供 Rhino 上下文和对应的书籍快照。 */
internal fun evaluateParagraphScript(
    source: BookSource,
    book: Book,
    chapter: BookChapter,
    script: String,
    arguments: Map<String, Any>,
): String? = source.evalJS(script) {
    put("java", paragraphScriptBridge(source))
    put("book", book)
    put("chapter", chapter)
    arguments.forEach { (key, value) -> put(key, value) }
}?.toString()
