package io.legado.app.data.repository.debug

import io.legado.app.model.debug.DebugCategory
import io.legado.app.model.debug.DebugEvent
import io.legado.app.model.debug.DebugLevel
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DebugEventCenterTest {
    @Before
    fun setUp() = DebugEventCenter.clearSync()

    @After
    fun tearDown() = DebugEventCenter.clearSync()

    @Test
    fun `text export contains real line breaks`() = runTest {
        DebugEventCenter.emit(event("hello"))
        val text = DebugEventCenter.exportToText()
        assertTrue(text.lines().size > 5)
        assertFalse(text.contains("\\n"))
        assertTrue(text.contains("消息: hello\n"))
    }

    @Test
    fun `buffer retains only newest bounded events`() = runTest {
        repeat(DebugEventCenter.MAX_EVENTS + 3) { DebugEventCenter.emit(event("message $it")) }
        val events = DebugEventCenter.getRecentLogs()
        assertEquals(DebugEventCenter.MAX_EVENTS, events.size)
        assertEquals("message 502", events.first().message)
        assertEquals("message 3", events.last().message)
    }

    @Test
    fun `oversized text uses readable truncation marker`() = runTest {
        DebugEventCenter.emit(event("x".repeat(5000)))
        val message = DebugEventCenter.getRecentLogs().single().message
        assertTrue(message.contains("\n...[truncated"))
        assertTrue(message.length < 4200)
    }

    @Test
    fun `latest categories keep newest event and exclude ALL`() = runTest {
        DebugEventCenter.emit(event("old"))
        DebugEventCenter.emit(event("network").copy(category = DebugCategory.NETWORK))
        DebugEventCenter.emit(event("new"))
        DebugEventCenter.emit(event("all").copy(category = DebugCategory.ALL))
        val latest = DebugEventCenter.getLatestLogByCategory()
        assertEquals(2, latest.size)
        assertEquals("new", latest[DebugCategory.APP]?.message)
        assertEquals("network", latest[DebugCategory.NETWORK]?.message)
    }

    private fun event(message: String) = DebugEvent(
        level = DebugLevel.INFO,
        category = DebugCategory.APP,
        message = message
    )
}
