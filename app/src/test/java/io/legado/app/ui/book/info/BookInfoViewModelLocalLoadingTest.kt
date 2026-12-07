package io.legado.app.ui.book.info

import android.app.Application
import androidx.lifecycle.MutableLiveData
import io.legado.app.MainDispatcherRule
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.constant.BookType
import io.legado.app.data.entities.Book
import io.legado.app.model.localBook.LocalBook
import io.legado.app.utils.toastOnUi
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.spyk
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

class BookInfoViewModelLocalLoadingTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(StandardTestDispatcher())

    private val application = mockk<Application>(relaxed = true)
    private val bookData = mockk<MutableLiveData<Book>>(relaxed = true)
    private val book = Book(
        bookUrl = "local.epub",
        origin = BookType.localTag,
        type = BookType.text or BookType.local,
    )
    private lateinit var viewModel: BookInfoViewModel

    @Before
    fun setUp() {
        mockkObject(LocalBook, AppLog)
        mockkStatic("io.legado.app.utils.ToastUtilsKt")
        every { AppLog.put(any(), any(), any(), any(), any()) } returns Unit
        every { application.toastOnUi(any<Int>(), any()) } returns Unit
        every { LocalBook.upBookInfo(book) } returns Unit
        viewModel = spyk(BookInfoViewModel(application))
        every { viewModel.context } returns application
        every { viewModel.loadChapter(any(), any(), any(), any()) } returns Unit
        // 只替换通知出口，保留真实 execute 的 IO/Main 切换，不依赖 Android 主线程桩。
        BookInfoViewModel::class.java.getDeclaredField("bookData").apply {
            isAccessible = true
            set(viewModel, bookData)
        }
    }

    @After
    fun tearDown() {
        unmockkObject(LocalBook, AppLog)
        unmockkStatic("io.legado.app.utils.ToastUtilsKt")
    }

    @Test
    fun `本地信息在后台更新后回主线程发布并加载目录`() = runTest(mainDispatcherRule.dispatcher) {
        val mainThread = Thread.currentThread()
        val workerThread = AtomicReference<Thread>()
        val events = CopyOnWriteArrayList<String>()
        val requestScope = this
        every { LocalBook.upBookInfo(book) } answers {
            workerThread.set(Thread.currentThread())
            book.name = "已解析"
            events += "metadata"
        }
        every { bookData.postValue(book) } answers {
            assertSame(mainThread, Thread.currentThread())
            assertEquals("已解析", book.name)
            events += "publish"
        }
        every { viewModel.loadChapter(book, true, requestScope, false) } answers {
            assertSame(mainThread, Thread.currentThread())
            events += "chapters"
        }

        viewModel.loadBookInfo(book, scope = requestScope)
        assertTrue(events.isEmpty())
        coroutineContext.job.children.single().join()

        assertNotSame(mainThread, workerThread.get())
        assertEquals(listOf("metadata", "publish", "chapters"), events)
        verify(exactly = 0) { application.toastOnUi(any<Int>(), any()) }
    }

    @Test
    fun `本地信息失败在主线程反馈且不发布或加载目录`() = runTest(mainDispatcherRule.dispatcher) {
        val mainThread = Thread.currentThread()
        val failure = IllegalStateException("metadata failed")
        every { LocalBook.upBookInfo(book) } throws failure
        every { application.toastOnUi(R.string.error_get_book_info, any()) } answers {
            assertSame(mainThread, Thread.currentThread())
        }

        viewModel.loadBookInfo(book, scope = this)
        coroutineContext.job.children.single().join()

        verify(exactly = 1) {
            AppLog.put(any(), match<Throwable> { it === failure || it.cause === failure }, any(), any(), any())
        }
        verify(exactly = 1) { application.toastOnUi(R.string.error_get_book_info, any()) }
        verify(exactly = 0) { bookData.postValue(any()) }
        verify(exactly = 0) { viewModel.loadChapter(any(), any(), any(), any()) }
    }

    @Test
    fun `调用方提前取消后不解析也不反馈错误`() = runTest(mainDispatcherRule.dispatcher) {
        val requestScope = CoroutineScope(coroutineContext + Job())
        viewModel.loadBookInfo(book, scope = requestScope)
        val request = requestScope.coroutineContext.job.children.single()
        requestScope.cancel()
        request.join()

        verify(exactly = 0) { LocalBook.upBookInfo(any()) }
        verify(exactly = 0) { bookData.postValue(any()) }
        verify(exactly = 0) { viewModel.loadChapter(any(), any(), any(), any()) }
        verify(exactly = 0) { application.toastOnUi(any<Int>(), any()) }
    }

    @Test
    fun `解析期间取消后不再发布或加载目录`() = runTest(mainDispatcherRule.dispatcher) {
        val requestScope = CoroutineScope(coroutineContext + Job())
        every { LocalBook.upBookInfo(book) } answers { requestScope.cancel() }

        viewModel.loadBookInfo(book, scope = requestScope)
        requestScope.coroutineContext.job.children.single().join()

        verify(exactly = 1) { LocalBook.upBookInfo(book) }
        verify(exactly = 0) { bookData.postValue(any()) }
        verify(exactly = 0) { viewModel.loadChapter(any(), any(), any(), any()) }
        verify(exactly = 0) { application.toastOnUi(any<Int>(), any()) }
    }
}
