package io.legado.app.data.dao

import io.legado.app.data.entities.BookChapter
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChapterPrefixTest {
    @Test
    fun movingTailUrlIntoPrefixMustWaitButSwappingInsidePrefixIsSafe() {
        val chapters = listOf(BookChapter(url = "b", index = 0), BookChapter(url = "a", index = 1))
        assertFalse(canMergeChapterPrefix(chapters.take(1)) { "b" in it })
        assertTrue(canMergeChapterPrefix(chapters) { "c" in it })
    }

    @Test
    fun malformedPrefixCannotSilentlyCollapseRows() {
        val first = BookChapter(url = "a", index = 0)
        assertFalse(canMergeChapterPrefix(listOf(first, first.copy(index = 1))) { false })
        assertFalse(canMergeChapterPrefix(listOf(first, first.copy(url = "b"))) { false })
        assertFalse(canMergeChapterPrefix(listOf(first.copy(index = 1))) { false })
    }

    @Test
    fun largePrefixChecksEvenTheLastUrlWithoutExceedingSqlParameterLimit() {
        val chapters = List(1501) { BookChapter(url = "url-$it", index = it) }
        assertFalse(
            canMergeChapterPrefix(chapters) { urls ->
                assertTrue(urls.size + 2 <= 999)
                "url-1500" in urls
            },
        )
    }
}
