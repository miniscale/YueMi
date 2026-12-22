package io.legado.app.web.mcp

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test

class McpToolEnvelopeTest {
    @Test
    fun structuredContentThresholdUsesSerializedTextLength() {
        val gson = Gson()
        val limit = 128 * 1024
        for (length in listOf(limit - 1, limit, limit + 1)) {
            val empty = mapOf("ok" to true, "data" to "")
            val result = mapOf("ok" to true, "data" to "x".repeat(length - gson.toJson(empty).length))
            val text = gson.toJson(result)
            assertEquals(length, text.length)
            val envelope = mcpToolEnvelope(result, text)
            assertEquals(listOf(mapOf("type" to "text", "text" to text)), envelope["content"])
            assertEquals(false, envelope["isError"])
            assertEquals(length <= limit, envelope.containsKey("structuredContent"))
            if (length <= limit) assertSame(result, envelope["structuredContent"])
        }
    }

    @Test
    fun oversizedFailurePreservesErrorAndText() {
        val result = mapOf("ok" to false, "warnings" to listOf("失败".repeat(70_000)))
        val text = Gson().toJson(result)
        val envelope = mcpToolEnvelope(result, text)
        assertFalse(envelope.containsKey("structuredContent"))
        assertEquals(true, envelope["isError"])
        assertEquals(listOf(mapOf("type" to "text", "text" to text)), envelope["content"])
    }
}
