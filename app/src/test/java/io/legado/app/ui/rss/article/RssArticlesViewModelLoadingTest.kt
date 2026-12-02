package io.legado.app.ui.rss.article

import android.annotation.SuppressLint
import android.app.Application
import androidx.arch.core.executor.ArchTaskExecutor
import androidx.arch.core.executor.TaskExecutor
import io.legado.app.MainDispatcherRule
import io.legado.app.constant.AppLog
import io.legado.app.data.entities.RssSource
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.model.rss.Rss
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

class RssArticlesViewModelLoadingTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(StandardTestDispatcher())

    // JVM-only LiveData fixture; the delegate is always restored after each test.
    @SuppressLint("RestrictedApi")
    @org.junit.Before
    fun runLiveDataSynchronously() {
        ArchTaskExecutor.getInstance().setDelegate(object : TaskExecutor() {
            override fun executeOnDiskIO(runnable: Runnable) = runnable.run()
            override fun postToMainThread(runnable: Runnable) = runnable.run()
            override fun isMainThread() = true
        })
    }

    @SuppressLint("RestrictedApi")
    @org.junit.After
    fun restoreLiveDataExecutor() {
        ArchTaskExecutor.getInstance().setDelegate(null)
    }

    @Test
    fun `loadArticles failure clears loading state`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = newViewModel()
        mockRssFailure()
        try {
            viewModel.loadArticles(source())
            advanceUntilIdle()
            assertFalse(viewModel.isLoading)
        } finally {
            unmockkObject(Rss, AppLog)
        }
    }

    @Test
    fun `loadMore failure clears loading state`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = newViewModel()
        setNextPageUrl(viewModel, "https://example.org/page/2")
        val requestedPages = mutableListOf<Int>()
        mockRssFailure(requestedPages)
        try {
            viewModel.loadMore(source())
            advanceUntilIdle()
            assertFalse(viewModel.isLoading)
            assertEquals(1, viewModel.page)

            viewModel.loadMore(source())
            advanceUntilIdle()
            assertEquals(listOf(2, 2), requestedPages)
            assertEquals(1, viewModel.page)
        } finally {
            unmockkObject(Rss, AppLog)
        }
    }

    @Test
    fun `loadMore without next page url does not leave loading or increment page`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = newViewModel()

        viewModel.loadMore(source())

        assertFalse(viewModel.isLoading)
        assertEquals(1, viewModel.page)
    }

    private fun newViewModel() = RssArticlesViewModel(mockk<Application>(relaxed = true))

    private fun source() = RssSource(sourceUrl = "https://example.org/feed")

    private fun mockRssFailure(requestedPages: MutableList<Int>? = null) {
        mockkObject(AppLog, Rss)
        every { AppLog.put(any(), any(), any(), any(), any()) } returns Unit
        every { Rss.getArticles(any(), any(), any(), any(), any(), any(), any()) } answers {
            requestedPages?.add(arg<Int>(4))
            Coroutine.async(
                scope = firstArg(),
                context = mainDispatcherRule.dispatcher,
                executeContext = mainDispatcherRule.dispatcher
            ) { throw IllegalStateException("network failure") }
        }
    }

    private fun setNextPageUrl(viewModel: RssArticlesViewModel, url: String) {
        RssArticlesViewModel::class.java.getDeclaredField("nextPageUrl").apply {
            isAccessible = true
            set(viewModel, url)
        }
    }
}
