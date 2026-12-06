package io.legado.app.ui.book.read.page.provider

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.book.BookContent
import io.legado.app.help.book.getBookSource
import io.legado.app.model.ReadingLayoutPort
import io.legado.app.ui.book.read.page.entities.TextChapter
import kotlinx.coroutines.CoroutineScope

/** 适配现有排版单例；不提前初始化尺寸或画笔，也不复制共享画笔。 */
internal object DefaultReadingLayoutPort : ReadingLayoutPort {
    override fun createChapter(
        scope: CoroutineScope,
        book: Book,
        chapter: BookChapter,
        displayTitle: String,
        content: BookContent,
        chapterSize: Int,
    ): TextChapter = ChapterProvider.getTextChapterAsync(
        scope, book, chapter, displayTitle, content, chapterSize,
        LayoutContext.capture(book, book.getBookSource(), book.getPageAnim()),
    )

    override fun upViewSize(width: Int, height: Int, pageAnim: Int): Boolean =
        ChapterProvider.upViewSize(width, height, pageAnim)
}
