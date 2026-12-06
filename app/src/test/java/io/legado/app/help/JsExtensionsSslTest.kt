package io.legado.app.help

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import io.legado.app.constant.PreferKey
import io.legado.app.data.entities.BaseSource
import io.legado.app.help.config.AppConfig
import io.legado.app.help.http.SSLHelper
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import org.jsoup.Connection
import org.jsoup.Jsoup
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import splitties.init.appCtx
import javax.net.ssl.SSLHandshakeException

/** 验证请求构建时的 TLS 策略选择；不执行网络请求或真实证书握手。 */
class JsExtensionsSslTest {
    private lateinit var preferences: SharedPreferences
    private val java = object : JsExtensions {
        override fun getSource(): BaseSource? = null
        override fun getTag(): String? = null
    }
    private val url = "https://example.org/tls-contract"
    private val body = "{\"payload\":\"a&b=中\"}"

    @Before
    fun setUp() {
        val context = mockk<Context>(relaxed = true)
        preferences = mockk(relaxed = true)
        mockkStatic("splitties.init.AppCtxKt")
        every { appCtx } returns context
        mockkStatic(PreferenceManager::class)
        every { PreferenceManager.getDefaultSharedPreferences(context) } returns preferences
        every { preferences.getBoolean(any(), any()) } answers { secondArg() }
        every { preferences.getString(any(), any()) } answers { secondArg() }
        every { preferences.getInt(any(), any()) } answers { secondArg() }
        every { preferences.getLong(any(), any()) } answers { secondArg() }
        mockkStatic(Jsoup::class)
    }

    @After
    fun tearDown() {
        unmockkStatic(Jsoup::class)
        unmockkStatic(PreferenceManager::class)
        unmockkStatic("splitties.init.AppCtxKt")
    }

    @Test
    fun getDefaultsToVerifiedSsl() {
        assertRequest(Connection.Method.GET, unsafeSsl = false)
    }

    @Test
    fun headDefaultsToVerifiedSsl() {
        assertRequest(Connection.Method.HEAD, unsafeSsl = false)
    }

    @Test
    fun postDefaultsToVerifiedSsl() {
        assertRequest(Connection.Method.POST, unsafeSsl = false)
    }

    @Test
    fun getUsesOriginalUnsafeFactoryOnlyAfterOptIn() {
        assertRequest(Connection.Method.GET, unsafeSsl = true)
    }

    @Test
    fun headUsesOriginalUnsafeFactoryOnlyAfterOptIn() {
        assertRequest(Connection.Method.HEAD, unsafeSsl = true)
    }

    @Test
    fun postUsesOriginalUnsafeFactoryOnlyAfterOptIn() {
        assertRequest(Connection.Method.POST, unsafeSsl = true)
    }

    @Test
    fun defaultSslPropagatesHandshakeFailuresForEveryMethod() {
        assertFalse(AppConfig.unsafeSsl)
        for (method in listOf(Connection.Method.GET, Connection.Method.HEAD, Connection.Method.POST)) {
            val connection = mockConnection()
            // 模拟底层握手失败，只断言传播契约，不冒充真实的自签名证书验证。
            val failure = SSLHandshakeException("untrusted certificate")
            every { connection.execute() } throws failure

            assertSame(failure, assertThrows(SSLHandshakeException::class.java) {
                request(method, emptyMap(), null)
            })

            verify(exactly = 0) { connection.sslSocketFactory(any()) }
            verify(exactly = 1) { connection.execute() }
        }
    }

    private fun assertRequest(method: Connection.Method, unsafeSsl: Boolean) {
        if (unsafeSsl) {
            every { preferences.getBoolean(PreferKey.unsafeSsl, any()) } returns true
        } else {
            // 保留真实配置 getter，避免把“默认关闭”用测试自己的布尔 stub 证明。
            assertFalse(AppConfig.unsafeSsl)
        }
        for (timeout in listOf(null, 4321)) {
            val connection = mockConnection()
            val response = mockk<Connection.Response>()
            every { connection.execute() } returns response
            val headers = linkedMapOf("X-Test" to "header", "Content-Type" to "application/json")
            val originalHeaders = headers.toMap()

            assertSame(response, request(method, headers, timeout))

            verify(exactly = 1) { connection.timeout(timeout ?: 30000) }
            verify(exactly = 1) { connection.ignoreContentType(true) }
            verify(exactly = 1) { connection.followRedirects(false) }
            verify(exactly = 1) { connection.headers(originalHeaders) }
            verify(exactly = 1) { connection.method(method) }
            verify(exactly = 1) { connection.execute() }
            if (method == Connection.Method.POST) {
                verify(exactly = 1) { connection.requestBody(body) }
            } else {
                verify(exactly = 0) { connection.requestBody(any()) }
            }
            if (unsafeSsl) {
                verify(exactly = 1) {
                    connection.sslSocketFactory(SSLHelper.unsafeSSLSocketFactory)
                }
            } else {
                verify(exactly = 0) { connection.sslSocketFactory(any()) }
            }
            assertEquals(originalHeaders, headers)
        }
        verify { preferences.getBoolean(PreferKey.unsafeSsl, false) }
    }

    private fun mockConnection(): Connection {
        val connection = mockk<Connection>()
        every { Jsoup.connect(url) } returns connection
        every { connection.sslSocketFactory(any()) } returns connection
        every { connection.timeout(any()) } returns connection
        every { connection.ignoreContentType(any()) } returns connection
        every { connection.followRedirects(any()) } returns connection
        every { connection.headers(any()) } returns connection
        every { connection.method(any()) } returns connection
        every { connection.requestBody(any()) } returns connection
        return connection
    }

    private fun request(
        method: Connection.Method,
        headers: Map<String, String>,
        timeout: Int?
    ): Connection.Response = when (method) {
        Connection.Method.GET -> if (timeout == null) {
            java.get(url, headers)
        } else {
            java.get(url, headers, timeout)
        }
        Connection.Method.HEAD -> if (timeout == null) {
            java.head(url, headers)
        } else {
            java.head(url, headers, timeout)
        }
        Connection.Method.POST -> if (timeout == null) {
            java.post(url, body, headers)
        } else {
            java.post(url, body, headers, timeout)
        }
        else -> error("不支持的测试方法：$method")
    }
}
