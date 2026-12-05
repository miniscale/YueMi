package io.legado.app.ui.book.read.page.provider

import android.text.TextPaint
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.data.entities.Book
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Test
import org.junit.runner.RunWith

/** 捕获边界的回归：后一次任务和取消顺序不能改写前一次的测量输入。 */
@RunWith(AndroidJUnit4::class)
class LayoutContextTest {
    @Test
    fun capturedPaintAndPageModeDoNotFollowLaterProviderChanges() {
        val original = TextPaint(ChapterProvider.contentPaint)
        try {
            val first = LayoutContext.capture(Book(), null, 3)
            val firstSize = first.contentPaint.textSize
            ChapterProvider.contentPaint.textSize = firstSize + 10f
            val second = LayoutContext.capture(Book(), null, 0)
            assertNotSame(first.contentPaint, second.contentPaint)
            assertNotSame(first.contentPaint, ChapterProvider.contentPaint)
            assertEquals(firstSize, first.contentPaint.textSize)
            assertEquals(3, first.pageAnim)
            assertEquals(0, second.pageAnim)
            assertEquals(null, first.bookSource)
            assertEquals(firstSize, first.contentPaint.textSize)
        } finally {
            ChapterProvider.contentPaint.set(original)
        }
    }

    @Test
    fun sourceAndConfigurationAreCopiedBeforeNextLayout() {
        val source = io.legado.app.data.entities.BookSource(
            bookSourceUrl = "https://layout.invalid/a", header = "before",
            ruleContent = io.legado.app.data.entities.rule.ContentRule(content = "before"),
        )
        val config = io.legado.app.help.config.ReadBookConfig
        val oldSplit = config.titleSplitValue
        try {
            config.titleSplitValue = "first"
            val first = LayoutContext.capture(Book(), source, 0)
            config.titleSplitValue = "second"
            source.header = "after"
            source.ruleContent?.content = "after"
            val second = LayoutContext.capture(Book(), source, 3)
            assertEquals("first", first.titleSplitValue)
            assertEquals("second", second.titleSplitValue)
            assertEquals("before", first.bookSource?.header)
            assertEquals("before", first.bookSource?.ruleContent?.content)
            assertEquals("after", second.bookSource?.header)
        } finally {
            config.titleSplitValue = oldSplit
        }
    }

    @Test
    fun sameContextProducesSameLinesAfterOtherLayoutAndCancellation() = kotlinx.coroutines.runBlocking {
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
        val paint = TextPaint(ChapterProvider.contentPaint)
        val config = io.legado.app.help.config.ReadBookConfig
        val oldSplit = config.titleSplitValue
        val book = Book(bookUrl = "https://layout.invalid/book")
        val chapter = io.legado.app.data.entities.BookChapter(bookUrl = book.bookUrl, url = "https://layout.invalid/chapter")
        val content = io.legado.app.help.book.BookContent(false, List(20) { "同一份正文排版样本，用于检查尺寸配置切换后的行位置。" }, null)
        suspend fun signature(context: LayoutContext): List<String> {
            val result = ChapterProvider.getTextChapterAsync(scope, book, chapter, "标题", content, 1, context)
            return kotlinx.coroutines.withTimeout(20000) {
                val lines = arrayListOf<String>()
                for (page in result.layoutChannel) {
                    lines.add("page:${page.doublePage}:${page.paddingTop}")
                    page.lines.forEach { lines.add("${it.text}:${it.lineTop}:${it.lineBottom}:${it.lineBase}") }
                }
                lines
            }
        }
        try {
            val first = LayoutContext.capture(book, null, 0, 600, 800)
            val expected = signature(first)
            ChapterProvider.contentPaint.textSize += 10f
            config.titleSplitValue = "2"
            val other = LayoutContext.capture(book, null, 3, 1000, 500)
            val cancelled = ChapterProvider.getTextChapterAsync(scope, book, chapter, "标题", content, 1, other)
            cancelled.cancelLayout()
            assertEquals(expected, signature(first))
            signature(other)
            assertEquals(expected, signature(first))
        } finally {
            ChapterProvider.contentPaint.set(paint)
            config.titleSplitValue = oldSplit
            scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        }
    }

    @Test
    fun explicitDoublePageInputsDoNotRetainPreviousModeOrDimensions() {
        assertEquals(true, layoutDoublePage("2", 1200, 800, false, 0))
        assertEquals(false, layoutDoublePage("2", 1200, 800, false, 3))
        assertEquals(false, layoutDoublePage(null, 1200, 800, true, 0))
        assertEquals(false, layoutDoublePage("2", 800, 1200, false, 0))
        assertEquals(true, layoutDoublePage("3", 800, 1200, true, 0))
        assertEquals(true, layoutDoublePage("1", 800, 1200, false, 3))
        assertEquals(true, layoutDoublePage("2", 1200, 800, false, 0))
    }
}
