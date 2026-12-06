package io.legado.app.api.controller

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

/** 用虚拟时钟约束正文接口的查询次数、等待上限与取消边界。 */
@OptIn(ExperimentalCoroutinesApi::class)
class BookContentLookupTest {
    private class Queries {
        var book: Any? = Any()
        var chapter: Any? = null
        var bookReads = 0
        var chapterReads = 0
        var availableAtRead = Int.MAX_VALUE

        fun findBook(): Any? {
            bookReads++
            return book
        }

        fun findChapter(): Any? {
            chapterReads++
            return if (chapterReads >= availableAtRead) chapter else null
        }

        suspend fun find() = awaitBookContentContext(::findBook, ::findChapter)
    }

    @Test fun missingBookDoesNotQueryOrWaitForChapters() = runTest {
        val queries = Queries().apply { book = null }
        assertNull(queries.find())
        assertEquals(1, queries.bookReads)
        assertEquals(0, queries.chapterReads)
        assertEquals(0L, currentTime)
    }

    @Test fun existingChapterReturnsImmediately() = runTest {
        val queries = Queries().apply {
            chapter = Any()
            availableAtRead = 1
        }
        val result = queries.find()
        assertSame(queries.book, result?.first)
        assertSame(queries.chapter, result?.second)
        assertEquals(1, queries.chapterReads)
        assertEquals(0L, currentTime)
    }

    @Test fun existingBookWaitsUntilChapterArrives() = runTest {
        val queries = Queries().apply {
            chapter = Any()
            availableAtRead = 4
        }
        assertNotNull(queries.find())
        assertEquals(1, queries.bookReads)
        assertEquals(4, queries.chapterReads)
        assertEquals(3000L, currentTime)
    }

    @Test fun missingChapterKeepsThirtySecondLimit() = runTest {
        val queries = Queries()
        assertNull(queries.find())
        assertEquals(1, queries.bookReads)
        assertEquals(31, queries.chapterReads)
        assertEquals(30000L, currentTime)
    }

    @Test fun cancellationStopsFurtherQueries() = runTest {
        val queries = Queries()
        val job = launch { queries.find() }
        runCurrent()
        assertEquals(1, queries.chapterReads)
        advanceTimeBy(500)
        job.cancelAndJoin()
        advanceTimeBy(30000)
        runCurrent()
        assertTrue(job.isCancelled)
        assertEquals(1, queries.chapterReads)
    }
}
