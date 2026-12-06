package io.legado.app.model

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookProgress

/** 云进度仍按书名和作者共享，但异步结果与确认操作只能属于发起时的阅读会话。 */
internal class ReadingProgressGuard {
    private var identity: Triple<String, String, String>? = null
    private var token = Any()

    @Synchronized
    fun onBookChanged(book: Book?) {
        val next = book?.let { Triple(it.bookUrl, it.name, it.author) }
        if (next != identity) {
            identity = next
            invalidate()
        }
    }

    @Synchronized
    fun invalidate() {
        token = Any()
    }

    @Synchronized
    fun capture(book: Book): ReadingProgressSession =
        ReadingProgressSession(token, book.bookUrl, book.name, book.author)

    /** 检查和应用共用换书的锁，避免检查通过后全局书籍被替换。 */
    @Synchronized
    fun runIfCurrent(
        session: ReadingProgressSession,
        progress: BookProgress,
        action: () -> Unit
    ): Boolean {
        if (!matches(session, progress)) return false
        action()
        return true
    }

    @Synchronized
    fun matches(session: ReadingProgressSession, progress: BookProgress? = null): Boolean =
        session.token === token && identity?.first == session.bookUrl &&
            identity?.second == session.name &&
            identity?.third == session.author && (progress == null ||
            (progress.name == session.name && progress.author == session.author))
}

/** 不保留可变 Book 引用，防止换源或重进同一本书后旧确认重新变为有效。 */
internal data class ReadingProgressSession(
    val token: Any,
    val bookUrl: String,
    val name: String,
    val author: String
)
