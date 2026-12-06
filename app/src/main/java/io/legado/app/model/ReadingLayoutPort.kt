package io.legado.app.model

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.book.BookContent
import io.legado.app.ui.book.read.page.entities.TextChapter
import kotlinx.coroutines.CoroutineScope

/**
 * 阅读会话所需的最小排版入口，不向会话暴露全局尺寸和共享画笔。
 * 默认实现保留现有排版状态；测试可替换此端口而不初始化 Android 排版单例。
 */
internal interface ReadingLayoutPort {
    /** 沿用调用者 Scope 创建章节，排版上下文由实现于本次调用中捕获。 */
    fun createChapter(
        scope: CoroutineScope,
        book: Book,
        chapter: BookChapter,
        displayTitle: String,
        content: BookContent,
        chapterSize: Int,
    ): TextChapter

    /** 先更新排版尺寸；仅返回 true 时，会话才取消邻章并通知当前章重排。 */
    fun upViewSize(width: Int, height: Int, pageAnim: Int): Boolean
}
