package io.legado.app.help.webView

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RssBridgeSecurityTest {
    @Test
    fun originIncludesSchemeHostAndEffectivePort() {
        assertEquals("https://example.com", WebJsExtensions.rssOrigin("https://EXAMPLE.com/a?q=1"))
        assertEquals("https://example.com", WebJsExtensions.rssOrigin("https://example.com:443/a"))
        assertEquals("http://example.com", WebJsExtensions.rssOrigin("http://example.com:80/a"))
        assertEquals("https://example.com:8443", WebJsExtensions.rssOrigin("https://example.com:8443/a"))
    }

    @Test
    fun opaqueLocalAndMalformedOriginsFailClosed() {
        listOf(null, "", "source-key", "file:///tmp/a", "data:text/html,test", "about:blank",
            "https://user@example.com", "https://example.com:0", "https://example.com:65536")
            .forEach { assertNull(WebJsExtensions.rssOrigin(it)) }
    }

    @Test
    fun iframeAndCrossSiteCallsAreRejectedEvenWithKnownBridgeName() {
        val trusted = "https://example.com"
        assertTrue(WebJsExtensions.isRssBridgeCallerAllowed(trusted, "https://example.com:443", true))
        assertFalse(WebJsExtensions.isRssBridgeCallerAllowed(trusted, trusted, false))
        listOf("https://evil.example", "https://example.com.evil.example", "http://example.com",
            "https://example.com:8443", "null", null).forEach {
            assertFalse(WebJsExtensions.isRssBridgeCallerAllowed(trusted, it, true))
        }
        assertFalse(WebJsExtensions.isRssBridgeCallerAllowed(null, trusted, true))
    }

    @Test
    fun trustedReloadRetainsPermissionWithoutAuthorizingNewOrigin() {
        val trusted = WebJsExtensions.rssOrigin("https://example.com/start")
        repeat(2) {
            assertTrue(WebJsExtensions.isRssBridgeCallerAllowed(trusted, "https://example.com", true))
            assertFalse(WebJsExtensions.isRssBridgeCallerAllowed(trusted, "https://other.example", true))
        }
    }

    @Test
    fun scopedJavascriptKeepsAsyncHelpersWithoutRawNativeObjects() {
        val js = WebJsExtensions.RSS_JS_INJECTION
        assertTrue(js.contains("function run("))
        assertTrue(js.contains("function ajaxAwait("))
        assertTrue(js.contains("bridge.postMessage"))
        assertTrue(js.contains("bridge.onmessage"))
        assertFalse(js.contains("getFromMemory"))
        assertFalse(js.contains("getLoginInfo"))
        assertFalse(js.contains("window.${WebJsExtensions.nameSource}"))
    }
}
