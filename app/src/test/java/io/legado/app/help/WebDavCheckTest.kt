package io.legado.app.help

import io.legado.app.help.http.newCallResponse
import io.legado.app.lib.webdav.Authorization
import io.legado.app.lib.webdav.ObjectNotFoundException
import io.legado.app.lib.webdav.WebDav
import io.legado.app.lib.webdav.WebDavException
import io.mockk.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.ResponseBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.IOException

class WebDavCheckTest {
    private val client = mockk<OkHttpClient>()
    private lateinit var webDav: WebDav

    @Before fun setUp() {
        mockkStatic("io.legado.app.help.http.OkHttpUtilsKt")
        webDav = WebDav("https://example.com/dav/", Authorization("account", "password"))
        // 注入已有的懒加载客户端，避免测试触发全局 HTTP 客户端初始化或访问网络。
        WebDav::class.java.getDeclaredField("webDavClient\$delegate").apply {
            isAccessible = true
        }.set(webDav, lazyOf(client))
    }

    @After fun tearDown() = unmockkAll()

    @Test fun onlySuccessfulResponseAuthorizesAndOnly401ReturnsFalse() = runTest {
        listOf(200, 207, 401, 403, 404, 500, 503).forEach { code ->
            val response = mockk<Response>(relaxed = true)
            val body = mockk<ResponseBody>(relaxed = true)
            every { response.code } returns code
            every { response.isSuccessful } returns (code in 200..299)
            every { response.message } returns "HTTP $code"
            every { response.body } returns body
            every { body.string() } returns ""
            coEvery { client.newCallResponse(any(), any()) } returns response
            when (code) {
                200, 207 -> assertTrue(webDav.check())
                401 -> assertFalse(webDav.check())
                404 -> assertTrue(runCatching { webDav.check() }.exceptionOrNull() is ObjectNotFoundException)
                else -> {
                    val error = runCatching { webDav.check() }.exceptionOrNull()
                    assertTrue(error is WebDavException)
                    assertFalse(error is ObjectNotFoundException)
                }
            }
            verify(exactly = 1) { response.close() }
        }
    }

    @Test fun directoryCancellationIsNotConvertedToFalse() = runTest {
        val error = CancellationException("cancel directory")
        coEvery { client.newCallResponse(any(), any()) } throws error
        assertSame(error, runCatching { webDav.exists() }.exceptionOrNull())
        assertSame(error, runCatching { webDav.makeAsDir() }.exceptionOrNull())
    }

    @Test fun transportFailureAndCancellationPropagate() = runTest {
        listOf(IOException("offline"), CancellationException("cancel check")).forEach { error ->
            coEvery { client.newCallResponse(any(), any()) } throws error
            assertSame(error, runCatching { webDav.check() }.exceptionOrNull())
        }
    }
}
