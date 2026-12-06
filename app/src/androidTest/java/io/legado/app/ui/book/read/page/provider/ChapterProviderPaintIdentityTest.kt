package io.legado.app.ui.book.read.page.provider

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith

/** 样式刷新不能替换已排版行持有的共享画笔。 */
@RunWith(AndroidJUnit4::class)
class ChapterProviderPaintIdentityTest {
    @Test fun styleRefreshKeepsAllSharedPaintInstances() {
        val title = ChapterProvider.titlePaint
        val subtitle = ChapterProvider.titleSubPaint
        val content = ChapterProvider.contentPaint
        repeat(2) {
            ChapterProvider.upStyle()
            assertSame(title, ChapterProvider.titlePaint)
            assertSame(subtitle, ChapterProvider.titleSubPaint)
            assertSame(content, ChapterProvider.contentPaint)
        }
    }
}
