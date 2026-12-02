package io.legado.app.ui.book.read.page

import io.legado.app.ui.book.read.page.api.DataSource
import io.legado.app.ui.book.read.page.entities.TextChapter
import org.junit.Assert.assertEquals
import org.junit.Test

class DataSourceTest {
    @Test
    fun `page index belongs to each data source`() {
        val first = FakeDataSource(3)
        val second = FakeDataSource(8)
        val source: DataSource = first

        assertEquals(3, source.pageIndex)
        assertEquals(8, second.pageIndex)
        first.pageIndex = 5
        assertEquals(5, source.pageIndex)
        assertEquals(8, second.pageIndex)
    }

    private class FakeDataSource(override var pageIndex: Int) : DataSource {
        override val currentChapter: TextChapter? = null
        override val nextChapter: TextChapter? = null
        override val prevChapter: TextChapter? = null
        override val isScroll = false
        override fun hasNextChapter() = false
        override fun hasPrevChapter() = false
        override fun upContent(relativePosition: Int, resetPageOffset: Boolean) = Unit
    }
}
