package io.legado.app.web.mcp

import com.google.gson.JsonParser
import fi.iki.elonen.NanoHTTPD
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Socket

/** 通过真实 TCP 请求覆盖认证、JSON-RPC 分派以及请求体拒绝路径。 */
class McpHttpSocketTest {
    @Test
    fun authenticatedSocketProtocolAndFailurePaths() {
        mockkObject(McpServer)
        every { McpServer.isEnabled() } returns true
        every { McpServer.isModuleEnabled(any()) } returns true
        val server = McpHttpServer(0, { true to "socket-secret" }, McpServer::serve, {})
        try {
            server.start(NanoHTTPD.SOCKET_READ_TIMEOUT, true)
            val port = server.listeningPort
            fun request(body: String, token: String? = "socket-secret", length: String = body.toByteArray().size.toString()): Pair<Int, String> {
                Socket("127.0.0.1", port).use { socket ->
                    socket.soTimeout = 10_000
                    val auth = token?.let { "Authorization: Bearer $it\r\n" }.orEmpty()
                    val wire = "POST /mcp HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\nContent-Type: application/json\r\n${auth}Content-Length: $length\r\n\r\n$body"
                    socket.getOutputStream().write(wire.toByteArray())
                    socket.getOutputStream().flush()
                    socket.shutdownOutput()
                    val reply = socket.getInputStream().readBytes().toString(Charsets.UTF_8)
                    return reply.substringBefore("\r\n").split(' ')[1].toInt() to reply.substringAfter("\r\n\r\n")
                }
            }
            assertEquals(401, request("", null, "999999999").first)
            assertEquals(401, request("{}", "wrong").first)
            for (method in listOf("initialize", "tools/list")) {
                val (status, body) = request("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"$method\"}")
                assertEquals(200, status)
                assertTrue(body, JsonParser.parseString(body).asJsonObject.has("result"))
            }
            assertEquals(413, request("", length = "33554433").first)
            assertEquals(400, request("{}", length = "5").first)
            val invalid = request("{broken")
            assertEquals(200, invalid.first)
            assertEquals(-32700, JsonParser.parseString(invalid.second).asJsonObject.getAsJsonObject("error").get("code").asInt)
            val batch = List(101) { "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}" }.joinToString(",", "[", "]")
            val oversized = request(batch)
            assertEquals(-32600, JsonParser.parseString(oversized.second).asJsonObject.getAsJsonObject("error").get("code").asInt)
        } finally {
            server.stop()
            unmockkObject(McpServer)
        }
    }
}
