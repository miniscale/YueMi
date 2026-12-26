package io.legado.app.model

import io.legado.app.constant.ReadConstants
import io.legado.app.data.entities.Book

/** 预下载的节流时间只属于当前会话，不能通过进度保存写入数据库的目录版本。 */
internal class ReaderTocRefresh(private val guard: ReadingProgressGuard) {
    private var lastSession: ReadingProgressSession? = null
    private var lastAttempt = 0L

    fun begin(book: Book, now: Long = System.currentTimeMillis()): Request? = synchronized(guard) {
        val session = guard.capture(book)
        if (!guard.matches(session)) return null
        val checked = if (lastSession == session) maxOf(lastAttempt, book.lastCheckTime) else book.lastCheckTime
        if (now - checked < ReadConstants.TOC_UPDATE_MIN_INTERVAL_MS) return null
        lastSession = session
        lastAttempt = now
        Request(guard, session, book)
    }

    /** 解析器可改写地址、目录时间和配置，因此比较用的旧快照、解析副本和阅读对象彼此隔离。 */
    class Request(
        private val guard: ReadingProgressGuard,
        private val session: ReadingProgressSession,
        private val original: Book,
    ) {
        val previous = original.copy(readConfig = original.readConfig?.copy())
        val parsed = previous.copy(readConfig = previous.readConfig?.copy()).also {
            it.tocHtml = original.tocHtml
            it.infoHtml = original.infoHtml
            it.downloadUrls = original.downloadUrls?.toList()
        }

        fun isCurrent(current: Book?): Boolean = current === original && guard.matches(session) &&
            original.bookUrl == previous.bookUrl && original.origin == previous.origin &&
            original.tocUrl == previous.tocUrl && original.lastCheckTime == previous.lastCheckTime
    }
}
