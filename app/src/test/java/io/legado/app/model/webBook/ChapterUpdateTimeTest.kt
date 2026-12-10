package io.legado.app.model.webBook

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import org.junit.Assert.assertEquals
import org.junit.Test

class ChapterUpdateTimeTest {
    private val now = 1_800_000_000_000L

    @Test
    fun sourceTimeCorrectsExistingBookWithoutNewChapters() {
        val book = Book(latestChapterTime = now, totalChapterNum = 2)
        val chapters = listOf(chapter("1700000000000"), chapter("1700100000"))
        ChapterUpdateTime.update(book, chapters, now)
        assertEquals(1_700_100_000_000L, book.latestChapterTime)
    }

    @Test
    fun volumeAndUntimedEasterEggDoNotReplaceChapterTime() {
        val book = Book(latestChapterTime = now)
        val chapters = listOf(chapter("1700000000000"), chapter("1790000000000", true), BookChapter())
        ChapterUpdateTime.update(book, chapters, now)
        assertEquals(1_700_000_000_000L, book.latestChapterTime)
    }

    @Test
    fun invalidSourceFallsBackOnlyWhenDirectoryGrows() {
        val book = Book(latestChapterTime = 123L, totalChapterNum = 5)
        val chapters = listOf("", "0", "-1", "garbage", (now + 1000).toString()).map { chapter(it) }
        ChapterUpdateTime.update(book, chapters, now)
        assertEquals(123L, book.latestChapterTime)
        book.totalChapterNum = 4
        ChapterUpdateTime.update(book, chapters, now)
        assertEquals(now, book.latestChapterTime)
    }

    private fun chapter(time: String, volume: Boolean = false) = BookChapter(isVolume = volume).apply {
        variableMap["chapterUpdateTime"] = time
    }
}
