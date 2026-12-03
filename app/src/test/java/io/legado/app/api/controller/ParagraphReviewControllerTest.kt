package io.legado.app.api.controller

import io.legado.app.data.dao.BookChapterDao
import io.legado.app.data.dao.BookDao
import io.legado.app.data.dao.BookSourceDao
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.domain.gateway.ParagraphReviewGateway
import io.legado.app.domain.model.ParagraphReviewItem
import io.legado.app.domain.model.ParagraphReviewPage
import io.legado.app.domain.model.ReviewFilter
import io.legado.app.utils.GSON
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertThrows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ParagraphReviewControllerTest {
    private val books = mockk<BookDao>()
    private val chapters = mockk<BookChapterDao>()
    private val sources = mockk<BookSourceDao>()

    private fun body(
        page: Int = 0,
        filter: String = "all",
        rootId: String = "",
        sessionId: String = "",
        paragraphId: String = "7",
    ) = GSON.toJson(mapOf(
        "bookUrl" to "book",
        "chapterIndex" to 3,
        "paragraphId" to paragraphId,
        "page" to page,
        "filter" to filter,
        "rootId" to rootId,
        "sessionId" to sessionId,
    ))

    private fun api(
        gateway: ParagraphReviewGateway = emptyGateway(),
        identity: (BookSource) -> String = { it.toString() },
        native: (BookSource) -> Boolean = { true },
        capture: ((BookSource, Book, BookChapter, String) -> LegacyReviewFrame)? = null,
    ): ParagraphReviewApi {
        every { books.getBook("book") } returns Book(bookUrl = "book", origin = "source")
        every { chapters.getChapter("book", 3) } returns BookChapter(url = "chapter", bookUrl = "book", index = 3)
        every { sources.getBookSource("source") } returns BookSource(bookSourceUrl = "source")
        return ParagraphReviewApi(
            books,
            chapters,
            sources,
            gatewayFactory = { gateway },
            supportsNativeProtocol = native,
            captureLegacy = capture,
            sourceIdentity = identity,
        )
    }

    private fun emptyGateway(block: suspend (Int) -> Unit = {}) = object : ParagraphReviewGateway {
        override suspend fun loadPage(page: Int, filter: ReviewFilter): ParagraphReviewPage {
            block(page)
            return ParagraphReviewPage(listOf(ParagraphReviewItem("root", userId = "a")), page, true, "")
        }

        override suspend fun loadReplies(root: ParagraphReviewItem, page: Int): ParagraphReviewPage {
            block(page)
            return ParagraphReviewPage(emptyList(), page, false, "")
        }
    }

    @Test
    fun `title sentinel remains distinct from chapter summary in native requests`() = runTest {
        val api = api()
        assertTrue(api.load(body(paragraphId = "-1")).isSuccess)
        assertTrue(api.load(body(paragraphId = "0")).isSuccess)
        assertFalse(api.load(body(paragraphId = "-2")).isSuccess)
    }

    @Test
    fun `legacy token cannot cross accounts and invalidated token cannot revive`() = runTest {
        var account = "A"
        val api = api(identity = { account }, native = { false }, capture = { _, _, _, _ ->
            LegacyReviewFrame(account, "https://example.org/?account=$account", null)
        })
        val token = response(api.load(body()))["sessionId"].asString
        account = "B"
        val rejected = api.load(body(sessionId = token))
        assertFalse(rejected.isSuccess)
        assertEquals(null, rejected.data)
        val fresh = response(api.load(body()))
        assertEquals("B", fresh["legacy"].asJsonObject["html"].asString)
        account = "A"
        assertFalse(api.load(body(sessionId = token)).isSuccess)
    }

    @Test
    fun `legacy capture and capability changes cannot create a session`() = runTest {
        var account = "A"
        var captures = 0
        val api = api(identity = { account }, native = { false }, capture = { _, _, _, _ ->
            captures++
            account = "B"
            LegacyReviewFrame("private A", null, null)
        })
        assertFalse(api.load(body()).isSuccess)
        assertEquals(1, captures)
        val capabilityApi = api(identity = { account }, native = { account = "C"; false },
            capture = { _, _, _, _ -> captures++; LegacyReviewFrame("private", null, null) })
        assertFalse(capabilityApi.load(body()).isSuccess)
        assertEquals(1, captures)
    }

    @Test
    fun `same key source replacement and deletion permanently invalidate legacy token`() = runTest {
        val api = api(native = { false }, capture = { source, _, _, _ ->
            LegacyReviewFrame(source.bookSourceName, null, null)
        })
        val token = response(api.load(body()))["sessionId"].asString
        every { sources.getBookSource("source") } returns BookSource(bookSourceUrl = "source", bookSourceName = "updated")
        assertFalse(api.load(body(sessionId = token)).isSuccess)
        val fresh = response(api.load(body()))
        assertEquals("updated", fresh["legacy"].asJsonObject["html"].asString)
        val freshToken = fresh["sessionId"].asString
        every { sources.getBookSource("source") } returns null
        assertFalse(api.load(body(sessionId = freshToken)).isSuccess)
        every { sources.getBookSource("source") } returns BookSource(bookSourceUrl = "source", bookSourceName = "updated")
        assertFalse(api.load(body(sessionId = freshToken)).isSuccess)
    }

    @Test
    fun `native roots cannot cross accounts including mutex waiters and in flight result`() = runTest {
        var account = "A"
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val calls = mutableListOf<Int>()
        val api = api(emptyGateway { page ->
            calls += page
            if (page == 1) { entered.complete(Unit); release.await() }
        }, identity = { account })
        val token = response(api.load(body()))["sessionId"].asString
        val owner = async { api.load(body(page = 1, sessionId = token)) }
        entered.await()
        val waiter = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            api.load(body(rootId = "root", sessionId = token))
        }
        account = "B"
        release.complete(Unit)
        val rejectedOwner = owner.await()
        val rejectedWaiter = waiter.await()
        assertFalse(rejectedOwner.isSuccess)
        assertEquals(null, rejectedOwner.data)
        assertFalse(rejectedWaiter.isSuccess)
        assertEquals(null, rejectedWaiter.data)
        assertEquals(listOf(0, 1), calls)
        assertFalse(api.load(body(rootId = "root", sessionId = token)).isSuccess)
        assertTrue(api.load(body()).isSuccess)
    }

    @Test
    fun `real caller cancellation propagates after synchronous gateway return`() = runTest {
        val api = api(emptyGateway {
            kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]!!.cancel()
        })
        var returned = false
        val request = async {
            api.load(body())
            returned = true
        }
        try {
            request.await()
            throw AssertionError("Cancellation must propagate")
        } catch (_: CancellationException) {
            assertFalse(returned)
        }
    }

    private fun response(result: io.legado.app.api.ReturnData) =
        GSON.toJsonTree(result.data).asJsonObject

    @Test
    fun `first pages allocate independent sessions and continuation requires a token`() = runTest {
        val gateway = object : ParagraphReviewGateway {
            override suspend fun loadPage(page: Int, filter: ReviewFilter) =
                ParagraphReviewPage(emptyList(), page, true, "$page")

            override suspend fun loadReplies(root: ParagraphReviewItem, page: Int) =
                ParagraphReviewPage(emptyList(), page, false, "reply")
        }
        val api = api(gateway)
        val first = api.load(body())
        val second = api.load(body())
        val one = response(first)
        val two = response(second)

        assertTrue(first.isSuccess)
        assertTrue(second.isSuccess)
        assertNotEquals(one["sessionId"].asString, two["sessionId"].asString)
        assertEquals("native", one["mode"].asString)
        assertFalse(api.load(body(page = 1)).isSuccess)
        assertTrue(api.load(body(page = 1, sessionId = one["sessionId"].asString)).isSuccess)
    }

    @Test
    fun `reply paging uses server-captured minimal root and keeps per-filter roots`() = runTest {
        val replyRoots = mutableListOf<ParagraphReviewItem>()
        val gateway = object : ParagraphReviewGateway {
            override suspend fun loadPage(page: Int, filter: ReviewFilter): ParagraphReviewPage {
                val root = when (filter) {
                    ReviewFilter.ALL -> ParagraphReviewItem("root-all", userId = "user-a", content = "large payload")
                    ReviewFilter.IMAGE -> ParagraphReviewItem("root-image", userId = "user-b")
                    ReviewFilter.AUDIO -> ParagraphReviewItem("root-audio", userId = "user-c")
                }
                return ParagraphReviewPage(listOf(root), page, true, "$filter-$page")
            }

            override suspend fun loadReplies(root: ParagraphReviewItem, page: Int): ParagraphReviewPage {
                replyRoots += root
                return ParagraphReviewPage(emptyList(), page, true, "reply-$page")
            }
        }
        val api = api(gateway)
        val first = response(api.load(body()))
        val token = first["sessionId"].asString
        assertTrue(api.load(body(filter = "image", sessionId = token)).isSuccess)

        val reply = api.load(body(page = 0, rootId = "root-all", sessionId = token))
        assertTrue(reply.isSuccess)
        assertEquals("root-all", replyRoots.single().id)
        assertEquals("user-a", replyRoots.single().userId)
        assertEquals("", replyRoots.single().content)

        assertTrue(api.load(body(page = 1, rootId = "root-all", sessionId = token)).isSuccess)
        assertEquals(2, replyRoots.size)
        assertFalse(api.load(body(rootId = "unseen-root", sessionId = token)).isSuccess)
    }

    @Test
    fun `book and chapter ownership is validated before gateway execution`() = runTest {
        val gatewayCalls = mutableListOf<Int>()
        val api = api(object : ParagraphReviewGateway {
            override suspend fun loadPage(page: Int, filter: ReviewFilter): ParagraphReviewPage {
                gatewayCalls += page
                return ParagraphReviewPage(emptyList(), page, false, "")
            }

            override suspend fun loadReplies(root: ParagraphReviewItem, page: Int) =
                ParagraphReviewPage(emptyList(), page, false, "")
        })
        every { chapters.getChapter("book", 3) } returns BookChapter(url = "chapter", bookUrl = "other", index = 3)

        assertFalse(api.load(body()).isSuccess)
        assertTrue(gatewayCalls.isEmpty())
    }

    @Test
    fun `invalid paragraph ids and filters are rejected before database lookup`() = runTest {
        val api = ParagraphReviewApi(books, chapters, sources)

        assertFalse(api.load(body(paragraphId = "7);evil()")).isSuccess)
        assertFalse(api.load(body(filter = "video")).isSuccess)
        verify(exactly = 0) { books.getBook(any()) }
    }

    @Test
    fun `legacy fallback is a tagged response and rejects continuation`() = runTest {
        every { books.getBook("book") } returns Book(bookUrl = "book", origin = "source")
        every { chapters.getChapter("book", 3) } returns BookChapter(url = "chapter", bookUrl = "book", index = 3)
        every { sources.getBookSource("source") } returns BookSource(bookSourceUrl = "source")
        val api = ParagraphReviewApi(
            books, chapters, sources,
            supportsNativeProtocol = { false },
            captureLegacy = { _, _, _, id -> LegacyReviewFrame("<p>$id</p>", null, "https://example.org") },
            sourceIdentity = { it.toString() },
        )
        val first = api.load(body())
        assertTrue(first.isSuccess)
        val response = response(first)
        assertEquals("legacy", response["mode"].asString)
        assertEquals("<p>7</p>", response["legacy"].asJsonObject["html"].asString)
        assertFalse(api.load(body(page = 1, sessionId = response["sessionId"].asString)).isSuccess)
    }
}
