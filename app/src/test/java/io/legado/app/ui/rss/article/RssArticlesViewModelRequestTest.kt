package io.legado.app.ui.rss.article

import android.annotation.SuppressLint
import android.app.Application
import android.os.Bundle
import androidx.arch.core.executor.ArchTaskExecutor
import androidx.arch.core.executor.TaskExecutor
import io.legado.app.MainDispatcherRule
import io.legado.app.constant.AppLog
import io.legado.app.data.AppDatabase
import io.legado.app.data.appDb
import io.legado.app.data.dao.RssArticleDao
import io.legado.app.data.entities.RssArticle
import io.legado.app.data.entities.RssSource
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.model.rss.Rss
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class RssArticlesViewModelRequestTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(StandardTestDispatcher())

    private val requests = mutableListOf<PendingRequest>()
    private val dao = mockk<RssArticleDao>(relaxed = true)

    @SuppressLint("RestrictedApi")
    @Before
    fun setUp() {
        ArchTaskExecutor.getInstance().setDelegate(object : TaskExecutor() {
            override fun executeOnDiskIO(runnable: Runnable) = runnable.run()
            override fun postToMainThread(runnable: Runnable) = runnable.run()
            override fun isMainThread() = true
        })
        mockkStatic("io.legado.app.data.AppDatabaseKt")
        val database = mockk<AppDatabase>()
        every { appDb } returns database
        every { database.rssArticleDao } returns dao
        every { dao.append(*anyVararg()) } returns longArrayOf(1)
        mockkObject(Rss, AppLog)
        every { AppLog.put(any(), any(), any(), any(), any()) } returns Unit
        every { Rss.getArticles(any(), any(), any(), any(), any(), any(), any()) } answers {
            PendingRequest().also { requests += it }.coroutine
        }
    }

    @SuppressLint("RestrictedApi")
    @After
    fun tearDown() {
        ArchTaskExecutor.getInstance().setDelegate(null)
        unmockkObject(Rss, AppLog)
        unmockkStatic("io.legado.app.data.AppDatabaseKt")
    }

    @Test
    fun `late loadMore success cannot undo skip or write articles`() = runTest {
        val vm = newViewModel()
        setNextPageUrl(vm, "page2")
        vm.loadMore(source())
        vm.skipPage(10)
        val orderAfterSkip = vm.order

        requests.single().succeed(this, article("old"), "page3")

        assertEquals(10, vm.page)
        assertEquals(10, vm.pageLiveData.value)
        assertEquals(orderAfterSkip, vm.order)
        assertNull(nextPageUrl(vm))
        assertFalse(vm.isLoading)
        verify(exactly = 0) { dao.append(*anyVararg()) }
        verify(exactly = 1) { requests.single().coroutine.cancel(any()) }
    }

    @Test
    fun `late refresh success cannot overwrite newer request state or database`() = runTest {
        val vm = newViewModel()
        vm.loadArticles(source(), 1)
        vm.loadArticles(source(), 10)
        val currentOrder = vm.order

        requests.first().succeed(this, article("old"), "page2")

        assertEquals(10, vm.page)
        assertEquals(currentOrder, vm.order)
        assertNull(nextPageUrl(vm))
        assertTrue(vm.isLoading)
        assertNull(vm.loadFinallyLiveData.value)
        verify(exactly = 0) { dao.insert(*anyVararg()) }
        verify(exactly = 0) { dao.clearOld(any(), any(), any()) }
    }

    @Test
    fun `late error cannot end newer request or publish error`() = runTest {
        val vm = newViewModel()
        vm.loadArticles(source())
        vm.loadArticles(source(), 10)

        requests.first().fail(this)

        assertTrue(vm.isLoading)
        assertNull(vm.loadFinallyLiveData.value)
        assertNull(vm.loadErrorLiveData.value)
        verify(exactly = 0) { AppLog.put(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `late loadMore error cannot end newer refresh`() = runTest {
        val vm = newViewModel()
        setNextPageUrl(vm, "page2")
        vm.loadMore(source())
        vm.loadArticles(source(), 10)

        requests.first().fail(this)

        assertTrue(vm.isLoading)
        assertEquals(10, vm.page)
        assertNull(vm.loadErrorLiveData.value)
        assertNull(vm.loadFinallyLiveData.value)
    }

    @Test
    fun `skip alone invalidates refresh success and error`() = runTest {
        val vm = newViewModel()
        vm.loadArticles(source())
        vm.skipPage(10)

        requests.single().succeed(this, article("old"), "page2")
        requests.single().fail(this)

        assertEquals(10, vm.page)
        assertFalse(vm.isLoading)
        assertNull(nextPageUrl(vm))
        assertNull(vm.loadErrorLiveData.value)
        verify(exactly = 0) { dao.insert(*anyVararg()) }
    }

    @Test
    fun `current refresh and loadMore commit contiguous order and next page`() = runTest {
        val vm = newViewModel()
        vm.loadArticles(source(), 10)
        val firstOrder = vm.order
        val first = article("first")
        requests.single().succeed(this, first, "page11")
        assertFalse(vm.isLoading)
        assertEquals(firstOrder, first.order)
        assertEquals(firstOrder - 1, vm.order)
        assertEquals(10, vm.pageLiveData.value)
        assertEquals("page11", nextPageUrl(vm))

        vm.loadMore(source())
        val next = article("next")
        requests.last().succeed(this, next, "page12")

        assertFalse(vm.isLoading)
        assertEquals(11, vm.page)
        assertEquals(11, vm.pageLiveData.value)
        assertEquals(firstOrder - 1, next.order)
        assertEquals(firstOrder - 2, vm.order)
        assertEquals("page12", nextPageUrl(vm))
        verify(exactly = 1) { dao.insert(first) }
        verify(exactly = 1) { dao.append(next) }
    }

    @Test
    fun `init switching source invalidates pending request`() = runTest {
        val vm = newViewModel()
        vm.loadArticles(source())
        vm.init("new", "new-url")
        requests.single().succeed(this, article("old"), "old-next")

        assertNull(nextPageUrl(vm))
        verify(exactly = 0) { dao.insert(*anyVararg()) }
    }

    @Test
    fun `same identity init preserves pending request`() = runTest {
        val vm = newViewModel()
        vm.init("sort", "sort-url", "key")
        vm.loadArticles(source(), 10)
        val request = requests.single()
        val firstOrder = vm.order

        vm.init("sort", "sort-url", "key")

        assertTrue(vm.isLoading)
        assertEquals(10, vm.page)
        assertEquals(firstOrder, vm.order)
        verify(exactly = 0) { request.coroutine.cancel(any()) }
        val current = article("current")
        request.succeed(this, current, "page11")
        assertEquals("page11", nextPageUrl(vm))
        assertEquals(firstOrder - 1, vm.order)
        assertFalse(vm.isLoading)
        verify(exactly = 1) { dao.insert(current) }
    }

    @Test
    fun `same identity bundle init preserves next page and order`() = runTest {
        val vm = newViewModel()
        vm.init("sort", "sort-url", "key")
        vm.loadArticles(source(), 10)
        requests.single().succeed(this, article("current"), "page11")
        val currentOrder = vm.order
        val bundle = mockk<Bundle>()
        every { bundle.getString("sortName") } returns "sort"
        every { bundle.getString("sortUrl") } returns "sort-url"
        every { bundle.getString("searchKey") } returns "key"

        vm.init(bundle)

        assertEquals("page11", nextPageUrl(vm))
        assertEquals(currentOrder, vm.order)
        assertEquals(10, vm.page)
        assertEquals(10, vm.pageLiveData.value)
        assertFalse(vm.isLoading)
        vm.loadMore(source())
        assertEquals(2, requests.size)
        val next = article("next")
        requests.last().succeed(this, next, "page12")
        assertEquals(11, vm.page)
        assertEquals(currentOrder, next.order)
        verify(exactly = 1) { dao.append(next) }
    }

    @Test
    fun `null bundle init preserves pending request and pagination`() = runTest {
        val vm = newViewModel()
        vm.loadArticles(source(), 10)
        val request = requests.single()

        vm.init(null)

        assertTrue(vm.isLoading)
        assertEquals(10, vm.page)
        verify(exactly = 0) { request.coroutine.cancel(any()) }
        request.succeed(this, article("current"), "page11")
        val currentOrder = vm.order
        vm.init(null)
        assertEquals("page11", nextPageUrl(vm))
        assertEquals(currentOrder, vm.order)
        assertEquals(10, vm.pageLiveData.value)
        assertFalse(vm.isLoading)
    }

    @Test
    fun `new response waits for old insert and stale refresh cannot clear database`() = runTest {
        val vm = newViewModel()
        val oldInsertEntered = CompletableDeferred<Unit>()
        val releaseOldInsert = CountDownLatch(1)
        val newInsertEntered = CountDownLatch(1)
        val insertedLinks = CopyOnWriteArrayList<String>()
        every { dao.insert(*anyVararg()) } answers {
            val inserted = firstArg<Array<out RssArticle>>().single()
            if (inserted.link == "old") {
                oldInsertEntered.complete(Unit)
                check(releaseOldInsert.await(10, TimeUnit.SECONDS)) { "old insert was not released" }
            } else {
                newInsertEntered.countDown()
            }
            insertedLinks += inserted.link
        }
        vm.loadArticles(source(), 1)
        var oldCancelled = false
        val oldCallback = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                requests.first().succeed(this, article("old"), "page2")
            } catch (_: CancellationException) {
                oldCancelled = true
            }
        }
        val newCallback = try {
            oldInsertEntered.await()
            vm.loadArticles(source(), 10)
            val callback = launch(start = CoroutineStart.UNDISPATCHED) {
                requests.last().succeed(this, article("current"), "page11")
            }
            assertFalse(newInsertEntered.await(250, TimeUnit.MILLISECONDS))
            assertTrue(insertedLinks.isEmpty())
            assertTrue(vm.isLoading)
            assertEquals(10, vm.page)
            verify(exactly = 0) { dao.clearOld(any(), any(), any()) }
            callback
        } finally {
            releaseOldInsert.countDown()
        }
        val currentOrder = vm.order
        oldCallback.join()
        newCallback.join()

        assertTrue(oldCancelled)
        assertEquals(listOf("old", "current"), insertedLinks.toList())
        assertEquals(10, vm.page)
        assertEquals(10, vm.pageLiveData.value)
        assertEquals("page11", nextPageUrl(vm))
        assertEquals(currentOrder - 1, vm.order)
        assertFalse(vm.isLoading)
        assertEquals(true, vm.loadFinallyLiveData.value)
        verify(exactly = 1) { dao.clearOld(source().sourceUrl, "", currentOrder - 1) }
        verify(exactly = 1) { dao.clearOld(any(), any(), any()) }
    }

    @Test
    fun `current refresh error reports failure and clears loading`() = runTest {
        val vm = newViewModel()
        vm.loadArticles(source(), 10)
        val currentOrder = vm.order

        requests.single().fail(this)

        assertFalse(vm.isLoading)
        assertEquals(false, vm.loadFinallyLiveData.value)
        assertTrue(vm.loadErrorLiveData.value.orEmpty().contains("late failure"))
        assertEquals(10, vm.page)
        assertEquals(currentOrder, vm.order)
        assertNull(nextPageUrl(vm))
        verify(exactly = 1) {
            AppLog.put("rss获取内容失败", any<IllegalStateException>(), any(), any(), any())
        }
        verify(exactly = 0) { dao.insert(*anyVararg()) }
    }

    @Test
    fun `current loadMore error preserves pagination for retry and reports failure`() = runTest {
        val vm = newViewModel()
        vm.loadArticles(source(), 10)
        requests.single().succeed(this, article("current"), "page11")
        val currentOrder = vm.order
        vm.loadMore(source())

        requests.last().fail(this)

        assertFalse(vm.isLoading)
        assertEquals(false, vm.loadFinallyLiveData.value)
        assertTrue(vm.loadErrorLiveData.value.orEmpty().contains("late failure"))
        assertEquals(10, vm.page)
        assertEquals(10, vm.pageLiveData.value)
        assertEquals(currentOrder, vm.order)
        assertEquals("page11", nextPageUrl(vm))
        verify(exactly = 1) {
            AppLog.put("rss获取内容失败", any<IllegalStateException>(), any(), any(), any())
        }
        vm.loadMore(source())
        assertEquals(3, requests.size)
        verify(exactly = 2) {
            Rss.getArticles(any(), any(), "page11", any(), 11, any(), any())
        }
        verify(exactly = 0) { dao.append(*anyVararg()) }
    }

    @Test fun middleInsertAdvancesOrderButDuplicatesStop() = runTest {
        val vm = newViewModel()
        vm.loadArticles(source())
        requests.single().succeed(this, article("A"), "page2")
        val order = vm.order
        every { dao.append(*anyVararg()) } returnsMany listOf(longArrayOf(-1, 2, -1), longArrayOf(-1))
        vm.loadMore(source())
        requests.last().page(this, mutableListOf(article("A"), article("B"), article("C")))
        assertEquals(order - 3, vm.order)
        vm.loadMore(source())
        requests.last().succeed(this, article("C"), null)
        assertEquals(order - 3, vm.order)
        assertEquals(false, vm.loadFinallyLiveData.value)
    }

    private fun newViewModel() = RssArticlesViewModel(mockk<Application>(relaxed = true))
    private fun source() = RssSource(sourceUrl = "https://example.org/feed", ruleNextPage = "next")
    private fun article(link: String) = RssArticle(origin = "https://example.org/feed", link = link)

    private fun nextPageUrl(vm: RssArticlesViewModel): String? =
        nextPageField.get(vm) as String?

    private fun setNextPageUrl(vm: RssArticlesViewModel, value: String) {
        nextPageField.set(vm, value)
    }

    private val nextPageField
        get() = RssArticlesViewModel::class.java.getDeclaredField("nextPageUrl").apply {
            isAccessible = true
        }

    // 取消后仍交付回调，使测试也能覆盖代次检查。
    private class PendingRequest {
        val coroutine = mockk<Coroutine<Pair<MutableList<RssArticle>, String?>>>(relaxed = true)
        private lateinit var success: suspend CoroutineScope.(Pair<MutableList<RssArticle>, String?>) -> Unit
        private lateinit var error: suspend CoroutineScope.(Throwable) -> Unit

        init {
            every { coroutine.onSuccess(any(), any()) } answers {
                success = arg(1)
                coroutine
            }
            every { coroutine.onError(any(), any()) } answers {
                error = arg(1)
                coroutine
            }
        }

        suspend fun succeed(scope: CoroutineScope, article: RssArticle, next: String?) {
            success.invoke(scope, mutableListOf(article) to next)
        }

        suspend fun page(scope: CoroutineScope, articles: MutableList<RssArticle>) {
            success.invoke(scope, articles to "page3")
        }

        suspend fun fail(scope: CoroutineScope) {
            error.invoke(scope, IllegalStateException("late failure"))
        }
    }
}
