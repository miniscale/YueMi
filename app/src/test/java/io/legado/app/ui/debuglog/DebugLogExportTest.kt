package io.legado.app.ui.debuglog

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DebugLogExportTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `large export preserves full UTF8 text in distinct shareable cache files`() = runBlocking {
        val text = "调试日志\n".repeat(20_000)
        val first = createDebugLogExport(temporaryFolder.root) { text }
        val second = createDebugLogExport(temporaryFolder.root) { "second export" }
        assertEquals(text, first.readText())
        assertEquals("second export", second.readText())
        assertNotEquals(first, second)
        assertTrue(first.canonicalPath.startsWith(temporaryFolder.root.canonicalPath))
    }

    @Test
    fun `unwritable export location reports failure instead of returning nonexistent file`() = runBlocking {
        val blocked = temporaryFolder.newFile("blocked")
        val failure = runCatching { createDebugLogExport(blocked) { "log" } }.exceptionOrNull()
        assertTrue(failure is java.io.IOException)
    }
}
