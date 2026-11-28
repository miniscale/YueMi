package io.legado.app.model.webBook

import io.legado.app.constant.AppLog
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.spyk
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

@OptIn(ExperimentalCoroutinesApi::class)
class LazyContentManagerLifecycleTest {
    @Before
    fun setUp() {
        mockkObject(AppLog)
        every { AppLog.put(any(), any(), any(), any(), any()) } just Runs
    }

    @After
    fun tearDown() {
        unmockkObject(AppLog)
    }

    @Test
    fun `cancelled owner cannot start new prefetch work`() = runTest {
        val callback = mockk<LazyContentCallback>(relaxed = true)
        val manager = manager(backgroundScope, callback)
        backgroundScope.cancel()

        assertFalse(manager.prefetchNextPage())
        assertFalse(manager.isAnyPageLoading())
        verify(exactly = 0) { callback.onPageLoading(any()) }
    }

    @Test
    fun `discarded manager cannot restart in an otherwise active reading scope`() = runTest {
        val manager = manager(backgroundScope)
        manager.cancel()

        assertFalse(manager.prefetchNextPage())
        assertFalse(manager.isAnyPageLoading())
    }

    @Test
    fun `cancelling queued prefetch releases loading flag and allows retry`() = runTest {
        val manager = manager(backgroundScope)
        assertTrue(manager.prefetchNextPage())
        assertTrue(manager.isPageLoading(1))

        manager.cancelPrefetch()
        runCurrent()

        assertFalse(manager.isAnyPageLoading())
        assertFalse(manager.isCompleted.get())
        assertTrue(manager.prefetchNextPage())
        runCurrent()
        assertTrue(manager.isCompleted.get())
        assertFalse(manager.isAnyPageLoading())
        verify(exactly = 1) { manager.saveToCache() }
    }

    @Test
    fun `owner cancellation before job body runs releases loading flag`() = runTest {
        val manager = manager(backgroundScope)
        assertTrue(manager.prefetchNextPage())

        backgroundScope.cancel()
        runCurrent()

        assertFalse(manager.isAnyPageLoading())
        assertFalse(manager.isCompleted.get())
        verify(exactly = 0) { manager.saveToCache() }
    }

    @Test
    fun `repeated prefetch requests do not schedule duplicate work`() = runTest {
        val callback = mockk<LazyContentCallback>(relaxed = true)
        val manager = manager(backgroundScope, callback)

        assertTrue(manager.prefetchNextPage())
        assertFalse(manager.prefetchNextPage())
        runCurrent()

        assertTrue(manager.isCompleted.get())
        assertFalse(manager.prefetchNextPage())
        verify(exactly = 1) { callback.onPageLoading(1) }
        verify(exactly = 1) { manager.saveToCache() }
    }

    @Test
    fun `downloaded continuation blocks another request until layout is acknowledged`() = runTest {
        val callback = mockk<LazyContentCallback>(relaxed = true)
        val manager = manager(backgroundScope, callback)
        manager.pages[1] = PageContent("SECOND", null)

        manager.cancelPrefetch()
        assertTrue(manager.hasPendingContent())
        assertFalse(manager.prefetchNextPage())

        manager.onContentAppended(1)

        assertFalse(manager.hasPendingContent())
        assertTrue(manager.prefetchNextPage())
        runCurrent()
        assertTrue(manager.isCompleted.get())
    }

    @Test
    fun `duplicate acknowledgement cannot consume a later continuation`() = runTest {
        val manager = manager(backgroundScope, mockk(relaxed = true))
        manager.pages[1] = PageContent("SECOND", null)
        manager.onContentAppended(1)
        manager.pages[2] = PageContent("THIRD", null)

        manager.onContentAppended(1)
        assertTrue(manager.hasPendingContent())

        manager.onContentAppended(2)
        assertFalse(manager.hasPendingContent())
        manager.cancel()
        assertTrue(manager.pages.isEmpty())
        assertFalse(manager.hasPendingContent())
    }

    @Test
    fun `cancellation from loading callback cannot publish completion or save cache`() = runTest {
        val callback = mockk<LazyContentCallback>(relaxed = true)
        val manager = manager(backgroundScope, callback)
        every { callback.onPageLoading(any()) } answers { manager.cancelPrefetch() }

        assertTrue(manager.prefetchNextPage())
        runCurrent()

        assertFalse(manager.isCompleted.get())
        assertFalse(manager.isAnyPageLoading())
        verify(exactly = 0) { manager.saveToCache() }
    }

    @Test
    fun `cancellation during cache snapshot cannot drop later pages`() = runTest {
        val manager = manager(backgroundScope, stubCache = false)
        val firstPageRead = CountDownLatch(1)
        val continueReading = CountDownLatch(1)
        val pages = object : ConcurrentHashMap<Int, PageContent>() {
            override fun get(key: Int): PageContent? {
                val page = super.get(key)
                if (key == 0) {
                    firstPageRead.countDown()
                    check(continueReading.await(5, TimeUnit.SECONDS))
                }
                return page
            }
        }.apply {
            put(0, PageContent("FIRST", null))
            put(1, PageContent("SECOND", null))
        }
        // 将取消精确卡在首次读页之后，避免依赖线程抢占概率复现缓存截断。
        LazyContentManager::class.java.getDeclaredField("pages").apply {
            isAccessible = true
            set(manager, pages)
        }
        val snapshot = FutureTask { manager.getAllLoadedContent() }
        val snapshotThread = thread(isDaemon = true, name = "chapter-snapshot") { snapshot.run() }
        val cancellation = FutureTask { manager.cancel() }
        var cancellationThread: Thread? = null
        try {
            assertTrue(firstPageRead.await(5, TimeUnit.SECONDS))
            val cancelling = thread(isDaemon = true, name = "chapter-cancel") { cancellation.run() }
            cancellationThread = cancelling
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (!cancellation.isDone && cancelling.state != Thread.State.BLOCKED &&
                System.nanoTime() < deadline
            ) {
                Thread.yield()
            }
            assertTrue("取消应完成或等待正文快照", cancellation.isDone || cancelling.state == Thread.State.BLOCKED)
        } finally {
            continueReading.countDown()
            snapshotThread.join(5000)
            cancellationThread?.join(5000)
        }

        cancellation.get(5, TimeUnit.SECONDS)
        assertEquals("FIRST\nSECOND", snapshot.get(5, TimeUnit.SECONDS))
        assertTrue(manager.pages.isEmpty())
    }

    private fun TestScope.manager(
        scope: CoroutineScope,
        callback: LazyContentCallback? = null,
        stubCache: Boolean = true,
    ): LazyContentManager = LazyContentManager(
        scope = scope,
        bookSource = BookSource(),
        book = Book(bookUrl = "book"),
        bookChapter = BookChapter(bookUrl = "book", url = "chapter"),
        baseUrl = "https://example.test/chapter",
        redirectUrl = "https://example.test/chapter",
        initialBody = "",
        nextChapterUrl = null,
        nextContentUrlRule = "",
        contentRule = "",
        webJs = null,
        callback = callback,
        dispatcher = StandardTestDispatcher(testScheduler),
    ).let { if (stubCache) spyk(it) else it }.apply {
        pages[0] = PageContent("FIRST", null)
        if (stubCache) every { saveToCache() } just Runs
    }
}
