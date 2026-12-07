package io.legado.app.help.book

import io.legado.app.data.entities.BookChapter
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChapterSearchTest {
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
