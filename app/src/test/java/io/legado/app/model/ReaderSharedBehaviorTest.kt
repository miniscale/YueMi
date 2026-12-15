package io.legado.app.model

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookSource
import io.legado.app.ui.widget.FindOccurrence
import io.legado.app.ui.widget.LogFindState
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.*
import org.junit.Test

class ReaderSharedBehaviorTest {
    @Test fun logFindKeepsPositionAndWraps() {
        val state = LogFindState()
        val logs = listOf("aAa", "aa")
        state.search(logs, "AA")
        assertEquals(2, state.count)
        assertEquals(FindOccurrence(0, 0), state.current)
        state.move(-1)
        assertEquals(FindOccurrence(1, 0), state.current)
        state.search(logs + "aa", "aa", refresh = true)
        assertEquals(FindOccurrence(1, 0), state.current)
        state.search(listOf("aaaa"), "aa", refresh = true)
        assertEquals(FindOccurrence(0, 2), state.current)
        state.move(1)
        assertEquals(FindOccurrence(0, 0), state.current)
        state.search(logs, " ")
        state.move(1)
        assertNull(state.current)
    }

    @Test fun readingTimestampAndBookIdentityMatch() {
        val book = mockk<Book>()
        every { book.name } returns "书"
        every { book.author } returns "作者"
        every { book.durChapterTitle } returns null
        var stamp = 0L
        recordPageTime(book, { stamp = it }, enabled = true, device = { "设备" }) { id, name, author, title, now ->
            assertEquals(listOf("设备", "书", "作者", ""), listOf(id, name, author, title))
            assertEquals(stamp, now)
        }
        assertTrue(stamp > 0L)
        recordPageTime(book, { fail() }, enabled = false) { _, _, _, _, _ -> fail() }
    }

    @Test fun scriptSurfaceRemainsAvailable() {
        val java = paragraphScriptBridge(BookSource())
        val methods = java.javaClass.methods.map { it.name }
        assertTrue(methods.containsAll(listOf("refreshContent", "refreshBookInfo", "refreshBookToc", "showBrowser", "reLoginView")))
    }

    @Test fun bubbleClickIgnoresCaseAndBlankOverrides() {
        assertEquals("a", ParagraphBubbleSource.clickAction(mapOf("pClick" to "a", "click" to "b")))
        assertEquals("b", ParagraphBubbleSource.clickAction(mapOf("pclick" to " ", "CLICK" to "b")))
        assertNull(ParagraphBubbleSource.clickAction(emptyMap()))
    }
}
