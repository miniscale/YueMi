package io.legado.app.ui.main.homepage

import io.legado.app.data.entities.RssArticle
import io.legado.app.domain.model.ModuleItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Test

class HomepageModuleDataTest {
    @Test
    fun `模块按原始集 ID 和来源独立计数且包含禁用与未分集条目`() = runTest {
        val modules = listOf(
            ModuleItem(sourceUrl = "a", customSetId = "src_a"),
            ModuleItem(sourceUrl = "a", customSetId = "cs_1", isEnabled = false),
            ModuleItem(sourceUrl = "b", customSetId = "cs_1"),
            ModuleItem(sourceUrl = "b", customSetId = "rss_b"),
            ModuleItem(sourceUrl = "b"),
        )
        val bySet = modules.moduleCountsBySet()
        val bySource = modules.moduleCountsBySource()
        for (id in listOf("src_a", "cs_1", "rss_b", "custom://cs_1", "missing")) {
            assertEquals(modules.count { it.customSetId == id }, bySet[id] ?: 0)
        }
        for (url in listOf("a", "b", "missing")) {
            assertEquals(modules.count { it.sourceUrl == url }, bySource[url] ?: 0)
        }
    }

    @Test
    fun `RSS 在调用线程外清洗描述并保留顺序和空描述`() = runTest {
        val caller = Thread.currentThread()
        val articles = listOf(
            RssArticle(link = "1", title = "一", description = "<b>内容</b>", image = "封面", pubDate = "日期"),
            RssArticle(link = "2", title = "二"),
        )
        val books = articles.toHomepageBooks("rss", "来源") { html ->
            assertNotSame(caller, Thread.currentThread())
            assertEquals("<b>内容</b>", html)
            "内容"
        }
        assertEquals(listOf("1", "2"), books.map { it.bookUrl })
        assertEquals("内容", books[0].intro)
        assertNull(books[1].intro)
        assertEquals("一", books[0].name)
        assertEquals("rss", books[0].origin)
        assertEquals("来源", books[0].originName)
        assertEquals("来源", books[0].author)
        assertEquals("封面", books[0].coverUrl)
        assertEquals("日期", books[0].latestChapterTitle)
    }

    @Test
    fun `取消加载后不继续清洗其余文章`() = runTest {
        var cleaned = 0
        val job = launch(UnconfinedTestDispatcher(testScheduler)) {
            val articles = List(10) { RssArticle(description = "内容") }
            articles.toHomepageBooks("rss", "来源") {
                cleaned++
                throw CancellationException("test cancellation")
            }
        }
        job.join()
        assertEquals(1, cleaned)
    }

    @Test
    fun `分页去重保留首次出现顺序并处理本页重复项`() {
        val page = listOf("old", "new-b", "new-a", "new-b", "new-c", "new-a")
        assertEquals(
            listOf("new-b", "new-a", "new-c"),
            dedupeHomepagePage(setOf("old"), page) { it },
        )
    }
}
