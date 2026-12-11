package io.legado.app.web.mcp

import fi.iki.elonen.NanoHTTPD
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream

class McpBoundaryTest {
    @Test
    fun unauthenticatedRequestNeverReadsBody() {
        val session = mockk<NanoHTTPD.IHTTPSession>()
        every { session.parameters } returns emptyMap()
        every { session.headers } returns mapOf("content-length" to "999999999")
        val response = McpHttpServer.dispatch(session, true, "secret") { _, _, _ -> error("dispatch") }
        assertEquals(401, response.status.requestStatus)
        verify(exactly = 0) { session.inputStream }
    }

    @Test
    fun capacityRejectionDoesNotReadFifthBody() {
        val entered = java.util.concurrent.CountDownLatch(4)
        val release = java.util.concurrent.CountDownLatch(1)
        val executor = java.util.concurrent.Executors.newFixedThreadPool(4)
        fun session() = mockk<NanoHTTPD.IHTTPSession>().also {
            every { it.parameters } returns emptyMap()
            every { it.headers } returns mapOf("authorization" to "Bearer secret", "content-length" to "0")
            every { it.method } returns NanoHTTPD.Method.POST
            every { it.uri } returns "/mcp"
            every { it.inputStream } returns ByteArrayInputStream(byteArrayOf())
        }
        try {
            val tasks = (1..4).map {
                executor.submit<NanoHTTPD.Response> {
                    McpHttpServer.dispatch(session(), true, "secret") { _, _, _ ->
                        entered.countDown()
                        check(release.await(10, java.util.concurrent.TimeUnit.SECONDS))
                        NanoHTTPD.newFixedLengthResponse("done")
                    }
                }
            }
            org.junit.Assert.assertTrue(entered.await(10, java.util.concurrent.TimeUnit.SECONDS))
            val fifth = session()
            assertEquals(503, McpHttpServer.dispatch(fifth, true, "secret") { _, _, _ -> error("dispatch") }.status.requestStatus)
            verify(exactly = 0) { fifth.inputStream }
            release.countDown()
            tasks.forEach { assertEquals(200, it.get(10, java.util.concurrent.TimeUnit.SECONDS).status.requestStatus) }
        } finally {
            release.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun authorizedMalformedAndOversizedBodiesAreRejected() {
        for ((length, body, status) in listOf(Triple("-1", "", 400), Triple("33554433", "", 413), Triple("5", "{}", 400))) {
            val session = mockk<NanoHTTPD.IHTTPSession>()
            every { session.parameters } returns emptyMap()
            every { session.headers } returns mapOf("authorization" to "Bearer secret", "content-length" to length)
            every { session.method } returns NanoHTTPD.Method.POST
            every { session.inputStream } returns ByteArrayInputStream(body.toByteArray())
            val response = McpHttpServer.dispatch(session, true, "secret") { _, _, _ -> error("dispatch") }
            assertEquals(status, response.status.requestStatus)
        }
    }
}
