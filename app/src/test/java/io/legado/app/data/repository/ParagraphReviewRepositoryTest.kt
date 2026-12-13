package io.legado.app.data.repository

import android.util.Log
import io.legado.app.help.CacheManager
import io.legado.app.help.http.CookieStore
import io.legado.app.utils.NetworkUtils
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.junit.Before
import org.junit.After
import io.legado.app.data.dao.BookChapterDao
import io.legado.app.data.dao.BookDao
import io.legado.app.data.dao.BookSourceDao
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.domain.model.ParagraphReviewContext
import io.legado.app.domain.model.ParagraphReviewItem
import io.legado.app.domain.model.ParagraphReviewLocator
import io.legado.app.domain.model.ReviewFilter
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ParagraphReviewRepositoryTest {
    private val books = mockk<BookDao>()
    private val chapters = mockk<BookChapterDao>()
    private val sources = mockk<BookSourceDao>()
    private val locator = ParagraphReviewLocator("book", "source", "chapter", 3, "7")
    private val cache = ParagraphReviewPageCache()
    private val cacheData = mutableMapOf<String, String>()
    private var cookie = ""
    private var sessionCookie = ""

    @Before fun mockRuntimeState() {
        mockkObject(CacheManager, CookieStore, NetworkUtils)
        mockkStatic(Log::class)
        every { Log.d(any(), any()) } returns 0
        every { CacheManager.get(any()) } answers { cacheData[firstArg<String>()] }
        every { CookieStore.authenticationFingerprint() } answers { "$cookie|$sessionCookie" }
        every { NetworkUtils.getSubDomain(any()) } answers { firstArg() }
    }

    @After fun restoreRuntimeState() {
        unmockkObject(CacheManager, CookieStore, NetworkUtils)
        unmockkStatic(Log::class)
    }

    @Test fun `digest hex encoding matches all byte values including leading zeroes`() {
        val bytes = ByteArray(256) { it.toByte() }
        val expected = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
        assertEquals(expected, paragraphReviewDigestHex(bytes))
        assertEquals("", paragraphReviewDigestHex(byteArrayOf()))
        assertEquals("00010f107f80ff", paragraphReviewDigestHex(byteArrayOf(0, 1, 15, 16, 127, -128, -1)))
    }

    private fun setup() {
        every { books.getBook("book") } returns Book(bookUrl = "book", origin = "source")
        every { chapters.getChapter("book", 3) } returns BookChapter(url = "chapter", bookUrl = "book", index = 3)
        every { sources.getBookSource("source") } returns BookSource(bookSourceUrl = "source")
    }

    @Test fun `context uses captured chapter and bound paragraph without script interpolation`() = runTest {
        setup()
        val repository = ParagraphReviewRepository(books, chapters, sources, locator, pageCache = cache, logError = {}) { _, _, chapter, script, bindings ->
            assertEquals("chapter", chapter.url)
            assertTrue(script.contains("getNativeParagraphReviewContext(__paragraphId)"))
            assertEquals("7", bindings["__paragraphId"])
            """{"version":1,"bookId":"123","chapterId":"456","paragraphId":"7"}"""
        }
        assertEquals("123", repository.resolveContext()?.context?.bookId)
    }

    @Test fun `changed chapter fails closed and logs the original error`() = runTest {
        setup()
        every { chapters.getChapter("book", 3) } returns BookChapter(url = "other", bookUrl = "book", index = 3)
        var failure: Throwable? = null
        val repository = ParagraphReviewRepository(books, chapters, sources, locator, pageCache = cache, logError = { failure = it }) { _, _, _, _, _ -> error("must not evaluate") }
        assertNull(repository.resolveContext())
        assertEquals("Chapter changed", failure?.message)
    }

    @Test fun `context cancellation is never converted into fallback`() = runTest {
        setup()
        val repository = ParagraphReviewRepository(books, chapters, sources, locator, pageCache = cache, logError = { error("must not log cancellation") }) { _, _, _, _, _ -> throw CancellationException("stop") }
        try {
            repository.resolveContext()
            fail("cancellation swallowed")
        } catch (_: CancellationException) { }
    }

    @Test fun `page and replies use zero based bound parameters and fixed functions`() = runTest {
        setup()
        val captured = mutableListOf<Pair<String, Map<String, Any>>>()
        val resolved = locator.copy(context = ParagraphReviewContext("123", "456", "7"))
        val repository = ParagraphReviewRepository(books, chapters, sources, resolved, pageCache = cache, logError = {}) { _, _, _, script, bindings ->
            captured += script to bindings
            """{"version":1,"page":0,"hasMore":false,"items":[]}"""
        }
        repository.loadPage(0, ReviewFilter.AUDIO)
        repository.loadReplies(ParagraphReviewItem(id = "root');evil()", userId = "user"), 0)
        assertEquals("audio", captured[0].second["__filter"])
        assertEquals(0, captured[0].second["__page"])
        assertEquals("123", captured[0].second["__bookId"])
        assertEquals("456", captured[0].second["__chapterId"])
        assertEquals("root');evil()", captured[1].second["__rootId"])
        assertEquals("user", captured[1].second["__userId"])
        assertFalse(captured[1].first.contains("evil"))
        assertTrue(captured[1].first.startsWith("getNativeParagraphReplies("))
    }

    @Test fun `unresolved gateway loads context lazily and reuses it for later requests`() = runTest {
        setup()
        var contexts = 0
        val repository = ParagraphReviewRepository(books, chapters, sources, locator, pageCache = cache, logError = {}) { _, _, _, script, _ ->
            if (script.contains("getNativeParagraphReviewContext(__paragraphId)")) {
                contexts++
                """{"version":1,"bookId":"123","chapterId":"456","paragraphId":"7"}"""
            } else {
                """{"version":1,"page":0,"hasMore":false,"items":[]}"""
            }
        }
        assertEquals(0, contexts)
        repository.loadPage(0, ReviewFilter.ALL)
        repository.loadPage(0, ReviewFilter.AUDIO)
        assertEquals(1, contexts)
    }

    @Test fun `unsupported source fails lazy first page without invoking review function`() = runTest {
        setup()
        var evaluations = 0
        val repository = ParagraphReviewRepository(books, chapters, sources, locator, pageCache = cache, logError = {}) { _, _, _, script, _ ->
            evaluations++
            assertTrue(script.contains("getNativeParagraphReviewContext(__paragraphId)"))
            null
        }
        try {
            repository.loadPage(0, ReviewFilter.ALL)
            fail("unsupported source accepted")
        } catch (error: IllegalStateException) {
            assertEquals("Paragraph review context unavailable", error.message)
        }
        assertEquals(1, evaluations)
    }

    @Test fun `cached context never bypasses current book identity validation`() = runTest {
        setup()
        val repository = ParagraphReviewRepository(books, chapters, sources, locator, pageCache = cache, logError = {}) { _, _, _, script, _ ->
            if (script.contains("getNativeParagraphReviewContext(__paragraphId)")) {
                """{"version":1,"bookId":"123","chapterId":"456","paragraphId":"7"}"""
            } else {
                """{"version":1,"page":0,"hasMore":false,"items":[]}"""
            }
        }
        repository.loadPage(0, ReviewFilter.ALL)
        every { books.getBook("book") } returns Book(bookUrl = "book", origin = "other")
        try {
            repository.loadPage(0, ReviewFilter.AUDIO)
            fail("changed source accepted")
        } catch (error: IllegalStateException) {
            assertEquals("Book source changed", error.message)
        }
    }

    @Test fun `reader snapshot skips book and chapter DAO but validates source revision`() = runTest {
        setup()
        var scripts = 0
        val repository = ParagraphReviewRepository(
            books, chapters, sources, locator, pageCache = cache, logError = {},
            initialContext = ParagraphReviewReaderContext(
                BookSource(bookSourceUrl = "source"),
                Book(bookUrl = "book", origin = "source"),
                BookChapter(url = "chapter", bookUrl = "book", index = 3),
            ),
        ) { _, _, _, script, _ ->
            scripts++
            if (script.contains("getNativeParagraphReviewContext(__paragraphId)")) {
                """{"version":1,"bookId":"123","chapterId":"456","paragraphId":"7"}"""
            } else {
                """{"version":1,"page":0,"hasMore":false,"items":[]}"""
            }
        }
        repository.loadPage(0, ReviewFilter.ALL)
        io.mockk.verify(exactly = 0) { books.getBook(any()) }
        io.mockk.verify(exactly = 0) { chapters.getChapter(any<String>(), any<Int>()) }
        io.mockk.verify(exactly = 5) { sources.getBookSource("source") }
        every { books.getBook("book") } returns Book(bookUrl = "book", origin = "other")
        assertEquals("Book source changed", runCatching { repository.loadPage(0, ReviewFilter.ALL) }.exceptionOrNull()?.message)
        assertEquals(2, scripts)
    }

    @Test fun `reader snapshot is checked before dispatching the first page to IO`() = runTest {
        setup()
        val caller = Thread.currentThread()
        var checkedOn: Thread? = null
        val repository = ParagraphReviewRepository(
            books, chapters, sources, locator, pageCache = cache, logError = {},
            initialContext = snapshot(BookSource(bookSourceUrl = "source")),
            isInitialContextActive = { checkedOn = Thread.currentThread(); true },
        ) { _, _, _, script, _ ->
            assertNotSame(caller, Thread.currentThread())
            if (script.contains("getNativeParagraphReviewContext(__paragraphId)")) {
                """{"version":1,"bookId":"123","chapterId":"456","paragraphId":"7"}"""
            } else {
                """{"version":1,"page":0,"hasMore":false,"items":[]}"""
            }
        }
        repository.loadPage(0, ReviewFilter.ALL)
        assertSame(caller, checkedOn)
    }

    @Test fun `inactive reader discards snapshot and validates current database`() = runTest {
        setup()
        every { books.getBook("book") } returns Book(bookUrl = "book", origin = "other")
        val repository = ParagraphReviewRepository(
            books, chapters, sources, locator, pageCache = cache, logError = {},
            initialContext = ParagraphReviewReaderContext(
                BookSource(bookSourceUrl = "source"), Book(bookUrl = "book", origin = "source"),
                BookChapter(url = "chapter", bookUrl = "book", index = 3),
            ),
            isInitialContextActive = { false },
        ) { _, _, _, _, _ -> error("must not evaluate") }
        assertEquals("Book source changed", runCatching { repository.loadPage(0, ReviewFilter.ALL) }.exceptionOrNull()?.message)
    }

    @Test fun `reader snapshot validates all locator keys before running scripts`() = runTest {
        setup()
        val repository = ParagraphReviewRepository(
            books, chapters, sources, locator, pageCache = cache, logError = {},
            initialContext = ParagraphReviewReaderContext(
                BookSource(bookSourceUrl = "source"), Book(bookUrl = "book", origin = "source"),
                BookChapter(url = "wrong", bookUrl = "book", index = 3),
            ),
        ) { _, _, _, _, _ -> error("must not evaluate") }
        assertEquals("Chapter changed", runCatching { repository.loadPage(0, ReviewFilter.ALL) }.exceptionOrNull()?.message)
    }

    private fun snapshot(source: BookSource) = ParagraphReviewReaderContext(
        source, Book(bookUrl = "book", origin = "source"),
        BookChapter(url = "chapter", bookUrl = "book", index = 3),
    )

    @Test fun `old reader snapshot rejects independently replaced source before evaluating`() = runTest {
        setup()
        val sourceA = BookSource(bookSourceUrl = "source", jsLib = "a")
        every { sources.getBookSource("source") } returns sourceA.copy(jsLib = "b")
        val repository = ParagraphReviewRepository(
            books, chapters, sources, locator, pageCache = cache, logError = {},
            initialContext = snapshot(sourceA),
        ) { _, _, _, _, _ -> error("must not evaluate stale snapshot") }
        assertTrue(runCatching { repository.loadPage(0, ReviewFilter.ALL) }
            .exceptionOrNull() is ReviewCardContextChangedException)
        io.mockk.verify(exactly = 0) { books.getBook(any()) }
        io.mockk.verify(exactly = 0) { chapters.getChapter(any<String>(), any<Int>()) }
    }

    @Test fun `source replacement or deletion during page rejects before caching`() = runTest {
        setup()
        val sourceA = BookSource(bookSourceUrl = "source", jsLib = "a")
        for (replacement in listOf(sourceA.copy(jsLib = "b"), null)) {
            var current: BookSource? = sourceA
            every { sources.getBookSource("source") } answers { current }
            var pages = 0
            val repository = ParagraphReviewRepository(
                books, chapters, sources, locator, pageCache = ParagraphReviewPageCache(), logError = {},
            ) { _, _, _, script, _ ->
                if (script.contains("getNativeParagraphReviewContext(__paragraphId)")) {
                    """{"version":1,"bookId":"123","chapterId":"456","paragraphId":"7"}"""
                } else {
                    pages++
                    if (pages == 1) current = replacement
                    """{"version":1,"page":0,"hasMore":false,"items":[]}"""
                }
            }
            assertTrue(runCatching { repository.loadPage(0, ReviewFilter.ALL) }
                .exceptionOrNull() is ReviewCardContextChangedException)
            current = sourceA.copy()
            repository.loadPage(0, ReviewFilter.ALL)
            assertEquals("rejected page must not be cached", 2, pages)
        }
    }

    @Test fun `source replacement during context prevents page script`() = runTest {
        setup()
        val sourceA = BookSource(bookSourceUrl = "source", jsLib = "a")
        var current = sourceA
        every { sources.getBookSource("source") } answers { current }
        val repository = ParagraphReviewRepository(books, chapters, sources, locator, pageCache = cache, logError = {}) { _, _, _, script, _ ->
            assertTrue(script.contains("getNativeParagraphReviewContext(__paragraphId)"))
            current = sourceA.copy(jsLib = "b")
            """{"version":1,"bookId":"123","chapterId":"456","paragraphId":"7"}"""
        }
        assertTrue(runCatching { repository.loadPage(0, ReviewFilter.ALL) }
            .exceptionOrNull() is ReviewCardContextChangedException)
    }

    @Test fun `unpersisted reader snapshot works without book chapter or source rows`() = runTest {
        every { sources.getBookSource("source") } returns null
        val source = BookSource(bookSourceUrl = "source", jsLib = "a")
        val repository = ParagraphReviewRepository(
            books, chapters, sources, locator, pageCache = cache, logError = {}, initialContext = snapshot(source),
        ) { _, _, _, script, _ ->
            if (script.contains("getNativeParagraphReviewContext(__paragraphId)")) {
                """{"version":1,"bookId":"123","chapterId":"456","paragraphId":"7"}"""
            } else """{"version":1,"page":0,"hasMore":false,"items":[]}"""
        }
        assertEquals(0, repository.loadPage(0, ReviewFilter.ALL).page)
        io.mockk.verify(exactly = 0) { books.getBook(any()) }
        io.mockk.verify(exactly = 0) { chapters.getChapter(any<String>(), any<Int>()) }
    }

    @Test fun `source appearing during unpersisted snapshot rejects even equal source`() = runTest {
        val source = BookSource(bookSourceUrl = "source", jsLib = "a")
        var current: BookSource? = null
        every { sources.getBookSource("source") } answers { current }
        val repository = ParagraphReviewRepository(
            books, chapters, sources, locator, pageCache = cache, logError = {}, initialContext = snapshot(source),
        ) { _, _, _, _, _ ->
            current = source.copy()
            """{"version":1,"bookId":"123","chapterId":"456","paragraphId":"7"}"""
        }
        assertTrue(runCatching { repository.loadPage(0, ReviewFilter.ALL) }
            .exceptionOrNull() is ReviewCardContextChangedException)
    }

    @Test fun `source lookup failure or cancellation never falls back to captured source`() = runTest {
        val source = BookSource(bookSourceUrl = "source")
        for (failure in listOf(IllegalStateException("database"), CancellationException("stop"))) {
            every { sources.getBookSource("source") } throws failure
            val repository = ParagraphReviewRepository(
                books, chapters, sources, locator, pageCache = cache, logError = {}, initialContext = snapshot(source),
            ) { _, _, _, _, _ -> error("must not evaluate") }
            val actual = runCatching { repository.loadPage(0, ReviewFilter.ALL) }.exceptionOrNull()
            assertEquals(failure.javaClass, actual?.javaClass)
            assertEquals(failure.message, actual?.message)
            assertTrue(generateSequence(actual) { it.cause }.any { it === failure })
        }
    }

    @Test fun `cache hit rechecks latest source after resolving caller snapshot`() = runTest {
        setup()
        val sourceA = BookSource(bookSourceUrl = "source", jsLib = "a")
        every { sources.getBookSource("source") } returns sourceA
        pageRepository { }.loadPage(0, ReviewFilter.ALL)
        var reads = 0
        every { sources.getBookSource("source") } answers {
            if (++reads == 1) sourceA else sourceA.copy(jsLib = "b")
        }
        val reopened = ParagraphReviewRepository(books, chapters, sources, locator, pageCache = cache, logError = {}) { _, _, _, _, _ ->
            error("cache hit must not evaluate")
        }
        assertTrue(runCatching { reopened.loadPage(0, ReviewFilter.ALL) }
            .exceptionOrNull() is ReviewCardContextChangedException)
        assertEquals(2, reads)
    }

    private fun pageRepository(at: ParagraphReviewLocator = locator, onScript: (String) -> Unit) =
        ParagraphReviewRepository(books, chapters, sources, at, pageCache = cache, logError = {}) { _, _, _, script, bindings ->
            onScript(script)
            if (script.contains("getNativeParagraphReviewContext(__paragraphId)")) {
                """{"version":1,"bookId":"123","chapterId":"456","paragraphId":"${bindings["__paragraphId"]}"}"""
            } else {
                """{"version":1,"page":${bindings["__page"]},"hasMore":false,"items":[]}"""
            }
        }

    @Test fun `reopened repository reuses first page without running context or page script`() = runTest {
        setup()
        var scripts = 0
        pageRepository { scripts++ }.loadPage(0, ReviewFilter.ALL)
        pageRepository { scripts++ }.loadPage(0, ReviewFilter.ALL)
        assertEquals(2, scripts)
    }

    @Test fun `cache separates filter paragraph book chapter source and supplied protocol context`() = runTest {
        setup()
        var pages = 0
        val countPage: (String) -> Unit = { if (it.startsWith("getNativeParagraphReviews(")) pages++ }
        pageRepository(onScript = countPage).loadPage(0, ReviewFilter.ALL)
        pageRepository(onScript = countPage).loadPage(0, ReviewFilter.AUDIO)
        pageRepository(locator.copy(paragraphId = "8"), countPage).loadPage(0, ReviewFilter.ALL)
        pageRepository(locator.copy(context = ParagraphReviewContext("999", "456", "7")), countPage)
            .loadPage(0, ReviewFilter.ALL)
        every { chapters.getChapter("book", 4) } returns BookChapter(url = "chapter2", bookUrl = "book", index = 4)
        pageRepository(locator.copy(chapterUrl = "chapter2", chapterIndex = 4), countPage).loadPage(0, ReviewFilter.ALL)
        every { books.getBook("book2") } returns Book(bookUrl = "book2", origin = "source")
        every { chapters.getChapter("book2", 3) } returns BookChapter(url = "chapter", bookUrl = "book2", index = 3)
        pageRepository(locator.copy(bookUrl = "book2"), countPage).loadPage(0, ReviewFilter.ALL)
        every { books.getBook("book") } returns Book(bookUrl = "book", origin = "source2")
        every { sources.getBookSource("source2") } returns BookSource(bookSourceUrl = "source2")
        pageRepository(locator.copy(sourceUrl = "source2"), countPage).loadPage(0, ReviewFilter.ALL)
        assertEquals(7, pages)
    }

    @Test fun `warm cache still rejects changed book chapter and missing source`() = runTest {
        setup()
        var scripts = 0
        val repository = pageRepository { scripts++ }
        repository.loadPage(0, ReviewFilter.ALL)
        every { books.getBook("book") } returns Book(bookUrl = "book", origin = "other")
        assertEquals("Book source changed", runCatching { repository.loadPage(0, ReviewFilter.ALL) }.exceptionOrNull()?.message)
        setup()
        every { chapters.getChapter("book", 3) } returns BookChapter(url = "other", bookUrl = "book", index = 3)
        assertEquals("Chapter changed", runCatching { repository.loadPage(0, ReviewFilter.ALL) }.exceptionOrNull()?.message)
        setup()
        every { sources.getBookSource("source") } returns null
        assertEquals("Source unavailable", runCatching { repository.loadPage(0, ReviewFilter.ALL) }.exceptionOrNull()?.message)
        assertEquals(2, scripts)
    }

    @Test fun `source edits and observable authentication changes invalidate page and context`() = runTest {
        setup()
        val source = BookSource(bookSourceUrl = "source", jsLib = "v1")
        every { sources.getBookSource("source") } returns source
        var scripts = 0
        val repository = pageRepository { scripts++ }
        suspend fun load() { repository.loadPage(0, ReviewFilter.ALL) }
        load()
        load()
        assertEquals(2, scripts)
        source.jsLib = "v2"
        load()
        source.mainJs = "v2"
        load()
        cacheData["loginHeader_source"] = "account-b"
        load()
        cacheData["userInfo_source"] = "encrypted-account-b"
        load()
        cacheData["sourceVariable_source"] = "token-b"
        load()
        cookie = "session=b"
        load()
        sessionCookie = "session=c"
        load()
        assertEquals(16, scripts)
    }

    @Test fun `later pages and replies always execute and failures are retried`() = runTest {
        setup()
        var pages = 0
        val repository = pageRepository { if (!it.contains("getNativeParagraphReviewContext(__paragraphId)")) pages++ }
        repeat(2) { repository.loadPage(1, ReviewFilter.ALL) }
        repeat(2) { repository.loadReplies(ParagraphReviewItem("root"), 0) }
        assertEquals(4, pages)
        var attempts = 0
        val failing = ParagraphReviewRepository(books, chapters, sources, locator, pageCache = cache, logError = {}) { _, _, _, script, _ ->
            if (script.contains("getNativeParagraphReviewContext(__paragraphId)")) {
                """{"version":1,"bookId":"123","chapterId":"456","paragraphId":"7"}"""
            } else {
                attempts++
                if (attempts == 1) error("network")
                if (attempts == 2) "invalid" else """{"version":1,"page":0,"hasMore":false,"items":[]}"""
            }
        }
        assertTrue(runCatching { failing.loadPage(0, ReviewFilter.ALL) }.isFailure)
        assertTrue(runCatching { failing.loadPage(0, ReviewFilter.ALL) }.isFailure)
        failing.loadPage(0, ReviewFilter.ALL)
        failing.loadPage(0, ReviewFilter.ALL)
        assertEquals(3, attempts)
    }

    @Test fun `account change during page rejects result before caching`() = runTest {
        setup()
        var identity = "account-a"
        var pages = 0
        val resolved = locator.copy(context = ParagraphReviewContext("123", "456", "7"))
        val repository = ParagraphReviewRepository(
            books, chapters, sources, resolved, pageCache = cache, logError = {},
            sourceIdentity = { identity },
        ) { _, _, _, _, bindings ->
            pages++
            if (pages == 1) identity = "account-b"
            """{"version":1,"page":${bindings["__page"]},"hasMore":false,"items":[]}"""
        }
        assertTrue(runCatching { repository.loadPage(0, ReviewFilter.ALL) }
            .exceptionOrNull() is ReviewCardContextChangedException)
        identity = "account-a"
        repository.loadPage(0, ReviewFilter.ALL)
        assertEquals(2, pages)
    }

    @Test fun `cache hit rechecks caller identity before returning`() = runTest {
        setup()
        val resolved = locator.copy(context = ParagraphReviewContext("123", "456", "7"))
        val warm = ParagraphReviewRepository(
            books, chapters, sources, resolved, pageCache = cache, logError = {},
            sourceIdentity = { "account-a" },
        ) { _, _, _, _, _ -> """{"version":1,"page":0,"hasMore":false,"items":[]}""" }
        warm.loadPage(0, ReviewFilter.ALL)
        var identityReads = 0
        val reopened = ParagraphReviewRepository(
            books, chapters, sources, resolved, pageCache = cache, logError = {},
            sourceIdentity = { if (++identityReads == 1) "account-a" else "account-b" },
        ) { _, _, _, _, _ -> error("warm cache must not evaluate") }
        assertTrue(runCatching { reopened.loadPage(0, ReviewFilter.ALL) }
            .exceptionOrNull() is ReviewCardContextChangedException)
        assertEquals(2, identityReads)
    }

    @Test fun `account change during context prevents page evaluation`() = runTest {
        setup()
        var identity = "account-a"
        var pages = 0
        val repository = ParagraphReviewRepository(
            books, chapters, sources, locator, pageCache = cache, logError = {},
            sourceIdentity = { identity },
        ) { _, _, _, script, _ ->
            if (script.contains("getNativeParagraphReviewContext(__paragraphId)")) {
                identity = "account-b"
                """{"version":1,"bookId":"123","chapterId":"456","paragraphId":"7"}"""
            } else {
                pages++
                """{"version":1,"page":0,"hasMore":false,"items":[]}"""
            }
        }
        assertTrue(runCatching { repository.loadPage(0, ReviewFilter.ALL) }
            .exceptionOrNull() is ReviewCardContextChangedException)
        assertEquals(0, pages)
    }

    @Test fun `account change during context never stores changed context under original account`() = runTest {
        setup()
        var identity = "account-a"
        var contexts = 0
        var pages = 0
        val repository = ParagraphReviewRepository(
            books, chapters, sources, locator, pageCache = cache,
            logError = { error("account changes must propagate without fallback") },
            sourceIdentity = { identity },
        ) { _, _, _, script, bindings ->
            if (script.contains("getNativeParagraphReviewContext(__paragraphId)")) {
                contexts++
                if (contexts == 1) {
                    identity = "account-b"
                    """{"version":1,"bookId":"999","chapterId":"456","paragraphId":"7"}"""
                } else {
                    """{"version":1,"bookId":"123","chapterId":"456","paragraphId":"7"}"""
                }
            } else {
                pages++
                assertEquals("123", bindings["__bookId"])
                """{"version":1,"page":0,"hasMore":false,"items":[]}"""
            }
        }
        assertTrue(runCatching { repository.loadPage(0, ReviewFilter.ALL) }
            .exceptionOrNull() is ReviewCardContextChangedException)
        assertEquals(0, pages)
        identity = "account-a"
        repository.loadPage(0, ReviewFilter.ALL)
        assertEquals(2, contexts)
        assertEquals(1, pages)
    }

    @Test fun `public context resolution propagates account change and retries original account`() = runTest {
        setup()
        var identity = "account-a"
        var contexts = 0
        val repository = ParagraphReviewRepository(
            books, chapters, sources, locator, pageCache = cache,
            logError = { error("account changes must propagate without fallback") },
            sourceIdentity = { identity },
        ) { _, _, _, _, _ ->
            contexts++
            if (contexts == 1) {
                identity = "account-b"
                """{"version":1,"bookId":"999","chapterId":"456","paragraphId":"7"}"""
            } else {
                """{"version":1,"bookId":"123","chapterId":"456","paragraphId":"7"}"""
            }
        }
        assertTrue(runCatching { repository.resolveContext() }
            .exceptionOrNull() is ReviewCardContextChangedException)
        identity = "account-a"
        assertEquals("123", repository.resolveContext()?.context?.bookId)
        assertEquals(2, contexts)
    }

    @Test fun `account change during later pages and replies rejects result`() = runTest {
        setup()
        var identity = "account-a"
        val resolved = locator.copy(context = ParagraphReviewContext("123", "456", "7"))
        val repository = ParagraphReviewRepository(
            books, chapters, sources, resolved, pageCache = cache, logError = {},
            sourceIdentity = { identity },
        ) { _, _, _, _, bindings ->
            identity = "account-b"
            """{"version":1,"page":${bindings["__page"]},"hasMore":false,"items":[]}"""
        }
        assertTrue(runCatching { repository.loadPage(1, ReviewFilter.ALL) }
            .exceptionOrNull() is ReviewCardContextChangedException)
        identity = "account-a"
        assertTrue(runCatching { repository.loadReplies(ParagraphReviewItem("root"), 0) }
            .exceptionOrNull() is ReviewCardContextChangedException)
    }

    @Test fun `wrong page and invalid source output propagate as errors`() = runTest {
        setup()
        val resolved = locator.copy(context = ParagraphReviewContext("123", "456", "7"))
        val repository = ParagraphReviewRepository(books, chapters, sources, resolved, pageCache = cache, logError = {}) { _, _, _, _, _ ->
            """{"version":1,"page":0,"hasMore":false,"items":[]}"""
        }
        try {
            repository.loadPage(1, ReviewFilter.ALL)
            fail("wrong page accepted")
        } catch (_: IllegalArgumentException) { }
    }
}
