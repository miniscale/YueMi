package io.legado.app.api.controller

import android.text.TextUtils
import io.legado.app.api.ReturnData
import io.legado.app.data.AppDatabase
import io.legado.app.data.appDb
import io.legado.app.data.dao.BookSourceDao
import io.legado.app.data.dao.ReplaceRuleDao
import io.legado.app.data.dao.RssSourceDao
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.ReplaceRule
import io.legado.app.data.entities.RssSource
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import io.mockk.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** Locks the existing response strings, DAO effects, and exception boundary during extraction. */
class SingleSaveControllerTest {
    private val database = mockk<AppDatabase>()
    private val books = mockk<BookSourceDao>()
    private val rss = mockk<RssSourceDao>()
    private val rules = mockk<ReplaceRuleDao>()

    @Before fun setUp() {
        mockkStatic("io.legado.app.data.AppDatabaseKt")
        mockkStatic(TextUtils::class)
        every { appDb } returns database
        every { database.bookSourceDao } returns books
        every { database.rssSourceDao } returns rss
        every { database.replaceRuleDao } returns rules
        every { TextUtils.isEmpty(any()) } answers { firstArg<CharSequence?>().isNullOrEmpty() }
    }

    @After fun tearDown() {
        unmockkStatic(TextUtils::class)
        unmockkStatic("io.legado.app.data.AppDatabaseKt")
    }

    @Test fun nullInputDoesNotTouchPersistence() {
        listOf(BookSourceController.saveSource(null), RssSourceController.saveSource(null),
            ReplaceRuleController.saveRule(null)).forEach { assertError(it, "数据不能为空") }
        verify { listOf(books, rss, rules) wasNot Called }
    }

    @Test fun invalidJsonPreservesEachControllerError() {
        listOf("{", "[]", "null").forEach { raw ->
            assertError(BookSourceController.saveSource(raw), "转换源失败")
            val cause = GSON.fromJsonObject<RssSource>(raw).exceptionOrNull()!!
            assertError(RssSourceController.saveSource(raw), "转换源失败${cause.localizedMessage}")
            assertError(ReplaceRuleController.saveRule(raw), "格式不对")
        }
        verify { listOf(books, rss, rules) wasNot Called }
    }

    @Test fun sourceValidationPreservesEmptyAndNullHandling() {
        listOf("{}", "{\"bookSourceName\":\"n\"}", "{\"bookSourceUrl\":\"u\"}",
            "{\"bookSourceName\":null,\"bookSourceUrl\":\"u\"}",
            "{\"bookSourceName\":\"n\",\"bookSourceUrl\":null}").forEach {
            assertError(BookSourceController.saveSource(it), "源名称和URL不能为空")
        }
        listOf("{}", "{\"sourceName\":\"n\"}", "{\"sourceUrl\":\"u\"}",
            "{\"sourceName\":null,\"sourceUrl\":\"u\"}",
            "{\"sourceName\":\"n\",\"sourceUrl\":null}").forEach {
            assertError(RssSourceController.saveSource(it), "源名称和URL不能为空")
        }
        verify { listOf(books, rss, rules) wasNot Called }
    }

    @Test fun validSourcesInsertExactlyOnceIncludingWhitespaceValues() {
        val savedBooks = mutableListOf<BookSource>()
        val savedRss = mutableListOf<RssSource>()
        every { books.insert(*anyVararg()) } answers {
            savedBooks.addAll(firstArg<Array<BookSource>>()); Unit
        }
        every { rss.insert(*anyVararg()) } answers {
            savedRss.addAll(firstArg<Array<RssSource>>()); Unit
        }
        assertSuccess(BookSourceController.saveSource("{\"bookSourceName\":\" \",\"bookSourceUrl\":\"book-url\"}"))
        assertSuccess(RssSourceController.saveSource("{\"sourceName\":\"rss-name\",\"sourceUrl\":\" \"}"))
        assertEquals(listOf("book-url"), savedBooks.map { it.bookSourceUrl })
        assertEquals(" ", savedBooks.single().bookSourceName)
        assertEquals(listOf("rss-name"), savedRss.map { it.sourceName })
        assertEquals(" ", savedRss.single().sourceUrl)
        verify(exactly = 1) { books.insert(*anyVararg()) }
        verify(exactly = 1) { rss.insert(*anyVararg()) }
    }

    @Test fun missingRuleOrderReadsMaxBeforeInsert() {
        val inserted = mutableListOf<ReplaceRule>()
        every { rules.maxOrder } returns 9
        every { rules.insert(*anyVararg()) } answers {
            inserted.addAll(firstArg<Array<ReplaceRule>>()); listOf(1L)
        }
        assertSuccess(ReplaceRuleController.saveRule("{}"))
        assertEquals(10, inserted.single().order)
        verifyOrder { rules.maxOrder; rules.insert(*anyVararg()) }
        verify(exactly = 1) { rules.maxOrder }
    }

    @Test fun explicitRuleOrderDoesNotQueryMax() {
        val inserted = mutableListOf<ReplaceRule>()
        every { rules.insert(*anyVararg()) } answers {
            inserted.addAll(firstArg<Array<ReplaceRule>>()); listOf(1L)
        }
        assertSuccess(ReplaceRuleController.saveRule("{\"order\":7}"))
        assertEquals(7, inserted.single().order)
        verify(exactly = 0) { rules.maxOrder }
    }

    @Test fun sentinelRuleOrderPreservesExistingIntegerOverflow() {
        var order: Int? = null
        every { rules.maxOrder } returns Int.MAX_VALUE
        every { rules.insert(*anyVararg()) } answers {
            order = firstArg<Array<ReplaceRule>>().single().order; listOf(1L)
        }
        assertSuccess(ReplaceRuleController.saveRule("{\"order\":-2147483648}"))
        assertEquals(Int.MIN_VALUE, order)
    }

    @Test fun persistenceErrorsAreNotReclassifiedAsJsonErrors() {
        val failure = IllegalStateException("disk failure")
        every { books.insert(*anyVararg()) } throws failure
        every { rss.insert(*anyVararg()) } throws failure
        every { rules.insert(*anyVararg()) } throws failure
        assertSame(failure, assertThrows(IllegalStateException::class.java) {
            BookSourceController.saveSource("{\"bookSourceName\":\"n\",\"bookSourceUrl\":\"u\"}")
        })
        assertSame(failure, assertThrows(IllegalStateException::class.java) {
            RssSourceController.saveSource("{\"sourceName\":\"n\",\"sourceUrl\":\"u\"}")
        })
        assertSame(failure, assertThrows(IllegalStateException::class.java) {
            ReplaceRuleController.saveRule("{\"order\":1}")
        })
    }

    @Test fun orderLookupErrorPropagatesBeforeInsert() {
        val failure = IllegalStateException("read failure")
        every { rules.maxOrder } throws failure
        assertSame(failure, assertThrows(IllegalStateException::class.java) {
            ReplaceRuleController.saveRule("{}")
        })
        verify(exactly = 0) { rules.insert(*anyVararg()) }
    }

    private fun assertError(result: ReturnData, message: String) {
        assertFalse(result.isSuccess)
        assertEquals(message, result.errorMsg)
        assertNull(result.data)
    }

    private fun assertSuccess(result: ReturnData) {
        assertTrue(result.isSuccess)
        assertEquals("", result.errorMsg)
        assertEquals("", result.data)
    }
}
