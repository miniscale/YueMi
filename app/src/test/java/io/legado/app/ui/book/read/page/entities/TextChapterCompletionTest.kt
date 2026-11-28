package io.legado.app.ui.book.read.page.entities

import io.legado.app.data.entities.BookChapter
import io.legado.app.model.webBook.LazyContentManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

class TextChapterCompletionTest {

    @Test
    fun `repeated completion queries do not save chapter content`() {
        val manager = manager(AtomicBoolean(true))
        val chapter = chapter().apply {
            useLazyLoading = true
            lazyContent = manager
        }

        repeat(3) {
            assertTrue(chapter.isFullyLoaded())
        }

        verify(exactly = 0) { manager.saveToCache() }
    }

    @Test
    fun `lazy completion follows the current manager state`() {
        val completed = AtomicBoolean(false)
        val chapter = chapter().apply {
            useLazyLoading = true
            lazyContent = manager(completed)
        }

        assertFalse(chapter.isFullyLoaded())
        completed.set(true)
        assertTrue(chapter.isFullyLoaded())
    }

    @Test
    fun `lazy chapter without a manager is not fully loaded`() {
        val chapter = chapter().apply { useLazyLoading = true }

        assertFalse(chapter.isFullyLoaded())
    }

    @Test
    fun `eager chapter does not require lazy completion`() {
        val manager = manager(AtomicBoolean(false))
        val chapter = chapter().apply { lazyContent = manager }

        assertTrue(chapter.isFullyLoaded())
        verify(exactly = 0) { manager.isCompleted }
        verify(exactly = 0) { manager.saveToCache() }
    }

    @Test
    fun `discarding chapter cancels lazy manager`() {
        val manager = manager(AtomicBoolean(false))
        val chapter = chapter().apply {
            useLazyLoading = true
            lazyContent = manager
        }

        chapter.cancelLayout()

        verify(exactly = 1) { manager.cancel() }
    }

    @Test
    fun `pausing reports pending layout while keeping the manager available for retry`() {
        val manager = manager(AtomicBoolean(false))
        every { manager.hasPendingContent() } returns true
        val chapter = chapter().apply { lazyContent = manager }

        assertTrue(chapter.cancelPendingLazyLoad())

        verify(exactly = 1) { manager.cancelPrefetch() }
        verify(exactly = 0) { manager.cancel() }
    }

    private fun manager(completed: AtomicBoolean): LazyContentManager = mockk(relaxed = true) {
        every { isCompleted } returns completed
    }

    private fun chapter() = TextChapter(
        chapter = BookChapter(),
        position = 0,
        title = "chapter",
        chaptersSize = 1,
        sameTitleRemoved = false,
        isVip = false,
        isPay = false,
        effectiveReplaceRules = null,
    )
}
