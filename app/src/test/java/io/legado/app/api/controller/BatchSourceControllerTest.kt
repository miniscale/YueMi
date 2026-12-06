package io.legado.app.api.controller

import io.legado.app.data.AppDatabase
import io.legado.app.data.appDb
import io.legado.app.data.dao.BookSourceDao
import io.legado.app.data.dao.RssSourceDao
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.RssSource
import io.mockk.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** 批量接口保留过滤与返回顺序，持久化只进入一次批量边界。 */
class BatchSourceControllerTest {
    private val database = mockk<AppDatabase>()
    private val books = mockk<BookSourceDao>()
    private val rss = mockk<RssSourceDao>()
    private val savedBooks = mutableListOf<BookSource>()
    private val savedRss = mutableListOf<RssSource>()

    @Before fun setUp() {
        mockkStatic("io.legado.app.data.AppDatabaseKt")
        every { appDb } returns database
        every { database.bookSourceDao } returns books
        every { database.rssSourceDao } returns rss
        every { books.insert(*anyVararg()) } answers {
            savedBooks.addAll(firstArg<Array<BookSource>>()); Unit
        }
        every { rss.insert(*anyVararg()) } answers {
            savedRss.addAll(firstArg<Array<RssSource>>()); Unit
        }
    }

    @After fun tearDown() = unmockkStatic("io.legado.app.data.AppDatabaseKt")

    @Test fun oneHundredAndThousandRowsUseOneCallPerRequest() {
        for (size in listOf(1, 100, 1000)) {
            clearMocks(books, rss, answers = false)
            savedBooks.clear()
            savedRss.clear()
            val bookJson = (0 until size).joinToString(",", "[", "]") {
                "{\"bookSourceName\":\"b$it\",\"bookSourceUrl\":\"https://b/$it\"}"
            }
            val rssJson = (0 until size).joinToString(",", "[", "]") {
                "{\"sourceName\":\"r$it\",\"sourceUrl\":\"https://r/$it\"}"
            }
            assertTrue(BookSourceController.saveSources(bookJson).isSuccess)
            assertTrue(RssSourceController.saveSources(rssJson).isSuccess)
            assertEquals(size, savedBooks.size)
            assertEquals(size, savedRss.size)
            verify(exactly = 1) { books.insert(*anyVararg()) }
            verify(exactly = 1) { rss.insert(*anyVararg()) }
        }
    }

    @Test fun filteringKeepsDuplicatesAndInputOrder() {
        val result = BookSourceController.saveSources("[{\"bookSourceName\":\"first\",\"bookSourceUrl\":\"same\"},{\"bookSourceName\":\" \",\"bookSourceUrl\":\"invalid\"},{\"bookSourceName\":\"last\",\"bookSourceUrl\":\"same\"}]")
        assertTrue(result.isSuccess)
        assertEquals(listOf("first", "last"), savedBooks.map { it.bookSourceName })
        assertEquals(savedBooks, result.data)
        val rssResult = RssSourceController.saveSources("[{\"sourceName\":\"first\",\"sourceUrl\":\"same\"},{\"sourceName\":\" \",\"sourceUrl\":\"invalid\"},{\"sourceName\":\"last\",\"sourceUrl\":\"same\"}]")
        assertTrue(rssResult.isSuccess)
        assertEquals(listOf("first", "last"), savedRss.map { it.sourceName })
        assertEquals(savedRss, rssResult.data)
    }

    @Test fun emptyAndInvalidInputsDoNotWrite() {
        for (raw in listOf(null, "null", "[]", "{")) {
            assertFalse(BookSourceController.saveSources(raw).isSuccess)
            assertFalse(RssSourceController.saveSources(raw).isSuccess)
        }
        assertEquals(emptyList<BookSource>(), BookSourceController.saveSources("[{}]").data)
        assertEquals(emptyList<RssSource>(), RssSourceController.saveSources("[{}]").data)
        verify(exactly = 0) { books.insert(*anyVararg()) }
        verify(exactly = 0) { rss.insert(*anyVararg()) }
    }

    @Test fun endpointErrorMessagesRemainDistinct() {
        assertEquals("数据为空", BookSourceController.saveSources(null).errorMsg)
        assertEquals("数据不能为空", RssSourceController.saveSources(null).errorMsg)
        for (raw in listOf("null", "[]", "{", "{}")) {
            assertEquals("转换源失败", BookSourceController.saveSources(raw).errorMsg)
            assertEquals("转换源失败", RssSourceController.saveSources(raw).errorMsg)
        }
        verify(exactly = 0) { books.insert(*anyVararg()) }
        verify(exactly = 0) { rss.insert(*anyVararg()) }
    }

    @Test fun persistenceFailurePropagatesUnchanged() {
        val failure = IllegalStateException("injected write failure")
        every { books.insert(*anyVararg()) } throws failure
        every { rss.insert(*anyVararg()) } throws failure
        assertSame(failure, assertThrows(IllegalStateException::class.java) {
            BookSourceController.saveSources("[{\"bookSourceName\":\"n\",\"bookSourceUrl\":\"u\"}]")
        })
        assertSame(failure, assertThrows(IllegalStateException::class.java) {
            RssSourceController.saveSources("[{\"sourceName\":\"n\",\"sourceUrl\":\"u\"}]")
        })
    }
}
