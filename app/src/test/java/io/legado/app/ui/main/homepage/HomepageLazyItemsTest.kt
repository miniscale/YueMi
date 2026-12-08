package io.legado.app.ui.main.homepage

import io.legado.app.data.entities.SearchBook
import io.legado.app.domain.model.HomepageModuleType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomepageLazyItemsTest {
    @Test
    fun `20 200 and 1000 waterfall books stay one item per book`() {
        listOf(20, 200, 1000).forEach { count ->
            val items = buildHomepageLazyItems(listOf(waterfallModule(count, hasMore = true)))
            assertEquals("header + books + footer for $count", count + 2, items.size)
            assertEquals(1, items.count { it is HomepageLazyItem.ModuleHeader })
            assertEquals(count, items.count { it is HomepageLazyItem.WaterfallBook })
            assertEquals(1, items.count { it is HomepageLazyItem.LoadMore })
            assertEquals(items.size, items.map { it.key }.toSet().size)
        }
    }

    @Test
    fun `appending books preserves existing item keys`() {
        val initial = buildHomepageLazyItems(listOf(waterfallModule(20, hasMore = true)))
            .map { it.key }
        val appended = buildHomepageLazyItems(listOf(waterfallModule(200, hasMore = true)))
            .map { it.key }

        val initialContent = initial.dropLast(1)
        assertEquals(initialContent, appended.take(initialContent.size))
        assertEquals("waterfall:load-more", initial.last())
        assertEquals("waterfall:load-more", appended.last())
        assertTrue(appended.size > initial.size)
    }

    @Test
    fun `non waterfall modules remain one full span content item`() {
        val module = HomepageModuleUi(
            sourceUrl = "source",
            setName = "set",
            globalId = "module",
            type = HomepageModuleType.Card,
            title = "Cards",
        )
        val items = buildHomepageLazyItems(listOf(module))

        assertEquals(
            listOf("module:header", "module:content"),
            items.map { it.key },
        )
    }

    private fun waterfallModule(count: Int, hasMore: Boolean): HomepageModuleUi {
        return HomepageModuleUi(
            sourceUrl = "source",
            setName = "set",
            globalId = "waterfall",
            type = HomepageModuleType.Waterfall,
            title = "Waterfall",
            state = ModuleLoadState.Loaded(
                books = List(count) { index ->
                    HomepageBookItemUi(
                        book = SearchBook(
                            bookUrl = "book-$index",
                            origin = "source",
                            name = "Book $index",
                        ),
                    )
                },
                hasMore = hasMore,
            ),
        )
    }
}
