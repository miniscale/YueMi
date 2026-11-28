package io.legado.app.model

import io.legado.app.MainDispatcherRule
import io.legado.app.constant.AppLog
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.model.webBook.LazyContentManager
import io.legado.app.ui.book.read.page.entities.TextChapter
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.slot
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReadBookLazyContentTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(StandardTestDispatcher())

    private val book = Book(bookUrl = "book-a")
    private val source = BookChapter(bookUrl = book.bookUrl, url = "chapter-a", index = 0)
    private val manager = mockk<LazyContentManager>(relaxed = true)

    @Before
    fun setUp() {
        mockkObject(AppLog)
        every { AppLog.putReaderDebug(any(), any(), any()) } just Runs
        ReadBook.book = book
        ReadBook.msg = null
        ReadBook.callBack = mockk(relaxed = true)
        ReadBook.prevTextChapter = null
        ReadBook.curTextChapter = null
        ReadBook.nextTextChapter = null
    }

    @After
    fun tearDown() {
        ReadBook.coroutineContext.cancelChildren()
        ReadBook.book = null
        ReadBook.msg = null
        ReadBook.callBack = null
        ReadBook.prevTextChapter = null
        ReadBook.curTextChapter = null
        ReadBook.nextTextChapter = null
        unmockkObject(AppLog)
    }

    @Test
    fun `late response appends to its retained chapter instead of current chapter`() =
        runTest(mainDispatcherRule.dispatcher) {
            val original = textChapter(source)
            val current = textChapter(
                BookChapter(bookUrl = book.bookUrl, url = "chapter-b", index = 1),
                mockk(relaxed = true),
            )
            ReadBook.prevTextChapter = original
            ReadBook.curTextChapter = current
            val callback = ReadBook.createLazyContentCallback(book, source)

            callback.onPageLoaded(manager, 1, "A_SECOND\nA_THIRD")
            runCurrent()

            verify(exactly = 1) { original.appendContent(listOf("A_SECOND", "A_THIRD"), any()) }
            verify(exactly = 0) { current.appendContent(any(), any()) }
            verify(exactly = 0) { ReadBook.callBack!!.upContent(any(), any(), any()) }
        }

    @Test
    fun `current chapter response appends and refreshes current view`() =
        runTest(mainDispatcherRule.dispatcher) {
            val current = textChapter(source)
            ReadBook.curTextChapter = current

            ReadBook.createLazyContentCallback(book, source).onPageLoaded(manager, 1, "A_SECOND")
            runCurrent()

            verify(exactly = 1) { current.appendContent(listOf("A_SECOND"), any()) }
            verify(exactly = 1) { ReadBook.callBack!!.upContent(0, false, any()) }
        }

    @Test
    fun `book switched before queued response is delivered receives no old content`() =
        runTest(mainDispatcherRule.dispatcher) {
            val original = textChapter(source)
            ReadBook.curTextChapter = original
            val callback = ReadBook.createLazyContentCallback(book, source)

            callback.onPageLoaded(manager, 1, "A_SECOND")
            ReadBook.book = Book(bookUrl = "book-b")
            runCurrent()

            verify(exactly = 0) { original.appendContent(any(), any()) }
            verify(exactly = 0) { ReadBook.callBack!!.upContent(any(), any(), any()) }
        }

    @Test
    fun `response for discarded layout is not appended to a reloaded copy of same chapter`() =
        runTest(mainDispatcherRule.dispatcher) {
            val callback = ReadBook.createLazyContentCallback(book, source)
            val replacement = textChapter(source.copy(), mockk(relaxed = true))
            ReadBook.curTextChapter = replacement

            callback.onPageLoaded(manager, 1, "OLD_LAYOUT_CONTENT")
            runCurrent()

            verify(exactly = 0) { replacement.appendContent(any(), any()) }
        }

    @Test
    fun `response for old layout is ignored when the same chapter instance is reused`() =
        runTest(mainDispatcherRule.dispatcher) {
            val callback = ReadBook.createLazyContentCallback(book, source)
            val replacement = textChapter(source, mockk(relaxed = true))
            ReadBook.curTextChapter = replacement

            callback.onPageLoaded(manager, 1, "OLD_LAYOUT_CONTENT")
            runCurrent()

            verify(exactly = 0) { replacement.appendContent(any(), any()) }
        }

    @Test
    fun `chapter removed from reading window before callback runs receives no content`() =
        runTest(mainDispatcherRule.dispatcher) {
            val original = textChapter(source)
            ReadBook.curTextChapter = original
            val callback = ReadBook.createLazyContentCallback(book, source)

            callback.onPageLoaded(manager, 1, "A_SECOND")
            ReadBook.curTextChapter = null
            runCurrent()

            verify(exactly = 0) { original.appendContent(any(), any()) }
        }

    @Test
    fun `clearing reading window cancels all retained layouts`() {
        val previous = textChapter(source)
        val current = textChapter(source.copy(index = 1))
        val next = textChapter(source.copy(index = 2))
        ReadBook.prevTextChapter = previous
        ReadBook.curTextChapter = current
        ReadBook.nextTextChapter = next

        ReadBook.clearTextChapter()

        verify(exactly = 1) { previous.cancelLayout() }
        verify(exactly = 1) { current.cancelLayout() }
        verify(exactly = 1) { next.cancelLayout() }
    }

    @Test
    fun `invalidating adjacent chapters cancels them once and preserves the current chapter`() {
        val previous = textChapter(source)
        val current = textChapter(source.copy(index = 1))
        val next = textChapter(source.copy(index = 2))
        ReadBook.prevTextChapter = previous
        ReadBook.curTextChapter = current
        ReadBook.nextTextChapter = next

        ReadBook.clearAdjacentTextChapters()
        ReadBook.clearAdjacentTextChapters()

        assertNull(ReadBook.prevTextChapter)
        assertSame(current, ReadBook.curTextChapter)
        assertNull(ReadBook.nextTextChapter)
        verify(exactly = 1) { previous.cancelLayout() }
        verify(exactly = 0) { current.cancelLayout() }
        verify(exactly = 1) { next.cancelLayout() }
    }

    @Test
    fun `download is acknowledged and view refreshed only after layout completes`() =
        runTest(mainDispatcherRule.dispatcher) {
            val current = textChapter(source)
            val completion = slot<(Throwable?) -> Unit>()
            every { current.appendContent(any(), capture(completion)) } just Runs
            ReadBook.curTextChapter = current

            ReadBook.createLazyContentCallback(book, source).onPageLoaded(manager, 1, "SECOND")
            runCurrent()

            verify(exactly = 0) { manager.onContentAppended(any()) }
            verify(exactly = 0) { ReadBook.callBack!!.upContent(any(), any(), any()) }

            completion.captured(null)
            runCurrent()

            verify(exactly = 1) { manager.onContentAppended(1) }
            verify(exactly = 1) { ReadBook.callBack!!.upContent(0, false, any()) }
        }

    @Test
    fun `empty continuation can be acknowledged without blocking the next page`() =
        runTest(mainDispatcherRule.dispatcher) {
            val current = textChapter(source)
            ReadBook.curTextChapter = current

            ReadBook.createLazyContentCallback(book, source).onPageLoaded(manager, 1, "\n \n")
            runCurrent()

            verify(exactly = 1) { current.appendContent(emptyList(), any()) }
            verify(exactly = 1) { manager.onContentAppended(1) }
        }

    @Test
    fun `failed continuation layout is discarded without acknowledging the page`() =
        runTest(mainDispatcherRule.dispatcher) {
            val current = textChapter(source)
            every { current.appendContent(any(), any()) } answers {
                secondArg<(Throwable?) -> Unit>().invoke(IllegalStateException("layout failed"))
            }
            ReadBook.curTextChapter = current

            ReadBook.createLazyContentCallback(book, source).onPageLoaded(manager, 1, "SECOND")
            runCurrent()

            verify(exactly = 0) { manager.onContentAppended(any()) }
            verify(exactly = 1) { current.cancelLayout() }
            assertNull(ReadBook.curTextChapter)
        }

    @Test
    fun `host cancellation discards pending layouts while retaining stable chapters`() {
        val previous = textChapter(source)
        val current = textChapter(source.copy(index = 1))
        val next = textChapter(source.copy(index = 2))
        every { previous.cancelPendingLazyLoad() } returns true
        every { current.cancelPendingLazyLoad() } returns false
        every { next.cancelPendingLazyLoad() } returns true
        ReadBook.prevTextChapter = previous
        ReadBook.curTextChapter = current
        ReadBook.nextTextChapter = next

        ReadBook.discardPendingLazyLayouts()

        assertNull(ReadBook.prevTextChapter)
        assertSame(current, ReadBook.curTextChapter)
        assertNull(ReadBook.nextTextChapter)
        verify(exactly = 1) { previous.cancelLayout() }
        verify(exactly = 0) { current.cancelLayout() }
        verify(exactly = 1) { next.cancelLayout() }
    }

    private fun textChapter(
        source: BookChapter,
        manager: LazyContentManager = this.manager,
    ): TextChapter = mockk(relaxed = true) {
        every { chapter } returns source
        every { lazyContent } returns manager
        every { appendContent(any(), any()) } answers {
            secondArg<(Throwable?) -> Unit>().invoke(null)
        }
    }
}
