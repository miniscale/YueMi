package io.legado.app.help.webView

import org.junit.Assert.assertTrue
import org.junit.Test

class LocalHtmlBridgePolicyTest {
    @Test
    fun policyPrecedesEveryTemplateToken() {
        val hostile = "<!doctype html><meta http-equiv='Content-Security-Policy' content='frame-src *'><base href='https://other.test'><iframe srcdoc='<script>attack()</script>'></iframe>"
        val html = LocalHtmlBridgePolicy.protect(hostile)
        assertTrue(html.indexOf("frame-src 'none'") < html.indexOf(hostile))
        assertTrue(html.contains("child-src 'none'"))
        assertTrue(html.contains("object-src 'none'"))
        assertTrue(html.contains("form-action 'none'"))
    }
}
