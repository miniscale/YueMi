package io.legado.app.help.http

import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.lang.reflect.Proxy
import java.util.zip.GZIPOutputStream

class DecompressInterceptorTest {
    private fun response(bytes: ByteArray, encoding: String?, explicit: Boolean = false): Response {
        val request = Request.Builder().url("https://example.test/").apply {
            if (explicit) header("Accept-Encoding", "deflate")
        }.build()
        val chain = Proxy.newProxyInstance(Interceptor.Chain::class.java.classLoader,
            arrayOf(Interceptor.Chain::class.java)) { _, method, args ->
            when (method.name) {
                "request" -> request
                "proceed" -> Response.Builder().request(args!![0] as Request)
                    .protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .header("Content-Length", bytes.size.toString())
                    .apply { if (encoding != null) header("Content-Encoding", encoding) }
                    .body(bytes.toResponseBody()).build()
                else -> error("Unexpected chain method ${method.name}")
            }
        } as Interceptor.Chain
        return DecompressInterceptor.intercept(chain)
    }

    @Test
    fun wrappedDeflateRemovesEncodingAndCompressedLength() {
        val bytes = "789ccb48cdc9c90700062c0215".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        response(bytes, "deflate").use {
            assertNull(it.header("Content-Encoding"))
            assertNull(it.header("Content-Length"))
            assertEquals(-1L, it.body.contentLength())
            assertEquals("hello", it.body.string())
        }
    }

    @Test
    fun gzipAndUncompressedBodiesRemainReadable() {
        val output = ByteArrayOutputStream()
        GZIPOutputStream(output).use { it.write("hello".toByteArray()) }
        response(output.toByteArray(), "gzip").use { assertEquals("hello", it.body.string()) }
        response("hello".toByteArray(), null).use { assertEquals("hello", it.body.string()) }
    }

    @Test
    fun explicitlyNegotiatedEncodingIsNotTransparentlyDecoded() {
        val bytes = byteArrayOf(1, 2, 3)
        response(bytes, "deflate", explicit = true).use {
            assertEquals("deflate", it.header("Content-Encoding"))
            assertArrayEquals(bytes, it.body.bytes())
        }
    }
}
