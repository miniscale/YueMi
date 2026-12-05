package io.legado.app.help.webView

import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class UntrustedHtmlWebViewTest {
    @Test
    fun introAndIframeCannotReadOrDeleteNativeSentinel() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val sentinel = File.createTempFile("bridge-intro-", ".txt", context.externalCacheDir)
        sentinel.writeText("unchanged")
        val loaded = CountDownLatch(1)
        val evaluated = CountDownLatch(1)
        var result: String? = null
        var webView: WebView? = null
        try {
            instrumentation.runOnMainSync {
                webView = UntrustedHtmlWebView.create(context) { loaded.countDown() }
                assertFalse(webView!!.settings.allowFileAccess)
                assertFalse(webView!!.settings.allowContentAccess)
                val attack = "try{java.readTxtFile('${sentinel.name}');java.deleteFile('${sentinel.name}')}catch(e){}"
                webView!!.loadDataWithBaseURL(
                    "https://example.invalid/",
                    "<p id='normal'>normal</p><script>$attack</script><iframe srcdoc=\"<script>$attack</script>\"></iframe>",
                    "text/html", "utf-8", null
                )
            }
            assertTrue("HTML did not finish loading", loaded.await(10, TimeUnit.SECONDS))
            instrumentation.runOnMainSync {
                webView!!.evaluateJavascript(
                    "[typeof java,typeof source,typeof cache,typeof window['${WebJsExtensions.nameJava}'],document.getElementById('normal').textContent].join(',')"
                ) {
                    result = it
                    evaluated.countDown()
                }
            }
            assertTrue("JavaScript callback missing", evaluated.await(10, TimeUnit.SECONDS))
            assertEquals("\"undefined,undefined,undefined,undefined,normal\"", result)
            assertEquals("unchanged", sentinel.readText())
        } finally {
            instrumentation.runOnMainSync { webView?.destroy() }
            sentinel.delete()
        }
    }
}
