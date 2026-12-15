package io.legado.app.help.book

import io.legado.app.data.entities.BookChapter
import io.legado.app.help.book.ChapterSearch.Filter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ChapterSearchTest {
    @Test
    fun `quick filters count each chapter once per type and skip volumes`() {
        val volume = BookChapter(title = "番外·彩蛋", isVolume = true)
        ChapterMarkers.set(volume, true, true, "彩蛋番外")
        val first = BookChapter(title = "番外 回家", index = 1)
        ChapterMarkers.set(first, true, true, "月票番外·彩蛋")
        val second = BookChapter(title = "终章", index = 2)
        ChapterMarkers.set(second, false, false, "彩蛋章")
        val third = BookChapter(title = "番外 后记", index = 3)
        val catalog = ChapterSearch.Catalog(listOf(volume, first, second, third))

        assertEquals(
            mapOf(Filter.IMAGE to 1, Filter.VIDEO to 1, Filter.EASTER_EGG to 2, Filter.EXTRA to 2),
            catalog.counts
        )
        assertEquals(listOf(1), catalog.search(Filter.VIDEO, "").map { it.index })
        assertEquals(listOf(1, 2), catalog.search(Filter.EASTER_EGG, "").map { it.index })
        assertEquals(listOf(1, 3), catalog.search(Filter.EXTRA, "").map { it.index })
    }

    @Test
    fun `quick filter and text search intersect and clear independently`() {
        val volume = BookChapter(title = "第一卷", isVolume = true)
        val first = BookChapter(title = "Chapter One", index = 7)
        ChapterMarkers.set(first, true, false, "")
        val second = BookChapter(title = "Chapter Two", index = 8)
        val third = BookChapter(title = "后记", index = 12)
        ChapterMarkers.set(third, true, false, "")
        val chapters = listOf(volume, first, second, third)
        val catalog = ChapterSearch.Catalog(chapters)

        assertEquals(listOf(7), catalog.search(Filter.IMAGE, " chapter ").map { it.index })
        assertTrue(catalog.search(Filter.IMAGE, "Two").isEmpty())
        assertEquals(listOf(7, 12), catalog.search(Filter.IMAGE, "").map { it.index })
        assertEquals(listOf(7, 8), catalog.search(null, "chapter").map { it.index })
        assertSame(volume, catalog.search(null, "第一卷").single())
        assertSame(chapters, catalog.search(null, " "))
        assertEquals(mapOf(Filter.IMAGE to 2), catalog.counts)
    }

    @Test
    fun `ordinary chapters and unrelated variables show no quick filters`() {
        val chapter = BookChapter(title = "序章")
        chapter.variableMap["custom"] = "图片视频彩蛋番外"
        assertTrue(ChapterSearch.Catalog(listOf(chapter)).counts.isEmpty())
        assertTrue(ChapterSearch.Catalog(emptyList()).counts.isEmpty())
    }

    @Test
    fun `image and video keywords match persisted markers without title hints`() {
        val chapter = BookChapter(title = "第十章 回家")
        ChapterMarkers.set(chapter, true, true, "")
        val restored = BookChapter(title = chapter.title, variable = chapter.variable)
        assertTrue(ChapterSearch.matches(restored, "图片"))
        assertTrue(ChapterSearch.matches(restored, "圖片"))
        assertTrue(ChapterSearch.matches(restored, "视频"))
        assertFalse(ChapterSearch.matches(restored, "番外"))
        assertFalse(ChapterSearch.matches(restored, "彩蛋"))
    }

    @Test
    fun `extra and easter egg keywords match full badge text`() {
        val chapter = BookChapter(title = "第十章 回家")
        ChapterMarkers.set(chapter, false, false, "月票番外·彩蛋")
        assertTrue(ChapterSearch.matches(chapter, "番外"))
        assertTrue(ChapterSearch.matches(chapter, "彩蛋"))
        assertTrue(ChapterSearch.matches(chapter, "月票"))
        assertFalse(ChapterSearch.matches(chapter, "图片"))
    }

    @Test
    fun `title matching and empty queries still work without markers`() {
        val chapter = BookChapter(title = "彩蛋章 番外 IMAGE")
        assertTrue(ChapterSearch.matches(chapter, "彩蛋"))
        assertTrue(ChapterSearch.matches(chapter, "番外"))
        assertTrue(ChapterSearch.matches(chapter, " image "))
        assertTrue(ChapterSearch.matches(chapter, " "))
        assertFalse(ChapterSearch.matches(chapter, "图片"))
    }

    @Test
    fun `hidden volume markers and unrelated variables do not produce results`() {
        val volume = BookChapter(title = "第一卷", isVolume = true)
        ChapterMarkers.set(volume, true, true, "彩蛋番外")
        assertFalse(ChapterSearch.matches(volume, "图片"))
        assertFalse(ChapterSearch.matches(volume, "番外"))
        assertTrue(ChapterSearch.matches(volume, "第一卷"))
        val chapter = BookChapter(title = "普通章节")
        chapter.variableMap["custom"] = "图片彩蛋番外"
        assertFalse(ChapterSearch.matches(chapter, "图片"))
        assertFalse(ChapterSearch.matches(chapter, "彩蛋"))
        assertFalse(ChapterSearch.matches(chapter, "番外"))
    }
}
