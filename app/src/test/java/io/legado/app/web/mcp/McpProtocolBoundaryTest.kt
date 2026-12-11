package io.legado.app.web.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class McpProtocolBoundaryTest {
    @Test
    fun rejectsInvalidProtocolTypes() {
        for (body in listOf(
            "{\"jsonrpc\":2,\"method\":\"ping\",\"id\":1}",
            "{\"jsonrpc\":\"2.0\",\"method\":true,\"id\":1}",
            "{\"jsonrpc\":\"2.0\",\"method\":\"ping\",\"id\":[]}",
            "{\"jsonrpc\":\"2.0\",\"method\":\"ping\",\"params\":[]}",
            "{\"jsonrpc\":\"2.0\",\"method\":\"tools/call\",\"id\":1,\"params\":{\"name\":false}}"
        )) {
            val response = McpServer.handleJsonRpc(body)!!.asJsonObject
            val code = response.getAsJsonObject("error").get("code").asInt
            org.junit.Assert.assertTrue("$body => $code", code == -32600 || code == -32602)
        }
    }

    @Test
    fun capsBatchAndSuppressesNotificationResponses() {
        val ping = "{\"jsonrpc\":\"2.0\",\"method\":\"ping\"}"
        assertNull(McpServer.handleJsonRpc(ping))
        assertNull(McpServer.handleJsonRpc("[$ping]"))
        val oversized = List(101) { ping }.joinToString(",", "[", "]")
        assertEquals(-32600, McpServer.handleJsonRpc(oversized)!!.asJsonObject.getAsJsonObject("error").get("code").asInt)
    }
}
