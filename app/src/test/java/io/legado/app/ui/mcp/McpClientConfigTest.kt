package io.legado.app.ui.mcp

import org.junit.Assert.assertEquals
import org.junit.Test

class McpClientConfigTest {
    @Test
    fun `配置保留完整地址与现有Bearer令牌`() {
        val token = "token-with-\"quotes\\and-unicode-令牌"
        val config = mcpClientConfig("http://192.0.2.1:1124/mcp", token)
        val server = config.getValue("mcpServers").getValue("legado")
        assertEquals("http://192.0.2.1:1124/mcp", server["url"])
        assertEquals(mapOf("Authorization" to "Bearer $token"), server["headers"])
    }
}
