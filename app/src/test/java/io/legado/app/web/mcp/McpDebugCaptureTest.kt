package io.legado.app.web.mcp

import com.google.gson.JsonParser
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class McpDebugCaptureTest {
    @Test
    fun errorCannotBecomeSuccessAfterCompletion() {
        val capture = McpDebugCapture()
        capture.record(-1, "failed")
        capture.record(1000, "complete")
        assertTrue(capture.done)
        assertTrue(capture.failed)
    }

    @Test
    fun logsHaveCountAndLengthCaps() {
        val capture = McpDebugCapture()
        capture.record(10, "progress")
        repeat(120) { capture.record(1, "x".repeat(5000)) }
        assertEquals(100, capture.snapshot().size)
        assertTrue(capture.snapshot().all { it.length == 4096 })
        assertTrue(capture.truncated)
        assertFalse(capture.done)
    }

    @Test
    fun timeoutDoesNotInventCompletion() = runTest {
        val capture = McpDebugCapture()
        capture.await(1)
        assertFalse(capture.done)
        assertFalse(capture.failed)
    }

    @Test
    fun timeoutMustBeFiniteBoundedInteger() {
        for (value in listOf("0", "121", "1.5", "\"30\"", "true", "null")) {
            val args = JsonParser.parseString("{\"timeout_seconds\":$value}").asJsonObject
            assertTrue(value, runCatching { McpModuleSupport.run { args.int("timeout_seconds", 30, 1, 120) } }.isFailure)
        }
    }
}
