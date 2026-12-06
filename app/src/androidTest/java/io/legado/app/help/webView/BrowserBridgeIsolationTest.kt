package io.legado.app.help.webView

import android.annotation.SuppressLint
import android.webkit.WebView
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** 使用真实 WebView 验证同源子框架也不能获得原生调用授权。 */
class BrowserBridgeIsolationTest {
    @SuppressLint("SetJavaScriptEnabled")
    @Test
    fun nativeGateRejectsSrcdocAndBlankFrames() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER))
        val done = CountDownLatch(1)
        val accepted = AtomicInteger()
        val rejectedFrames = AtomicInteger()
        lateinit var webView: WebView
        instrumentation.runOnMainSync {
            webView = WebView(instrumentation.targetContext)
            webView.settings.javaScriptEnabled = true
            WebViewCompat.addWebMessageListener(webView, "legadoRssBridge", setOf(ORIGIN)) {
                    _, message, origin, isMainFrame, _ ->
                if (!WebJsExtensions.isRssBridgeCallerAllowed(ORIGIN, origin.toString(), isMainFrame)) {
                    rejectedFrames.incrementAndGet()
                } else if (message.data == "done") {
                    done.countDown()
                } else {
                    accepted.incrementAndGet()
                }
            }
            // 故意不用 CSP：确认隔离依赖原生框架身份，而不是页面碰巧未加载 iframe。
            webView.loadDataWithBaseURL("$ORIGIN/", """
                <script>legadoRssBridge.postMessage('main');</script>
                <iframe srcdoc="<script>legadoRssBridge.postMessage('srcdoc')</script>"></iframe>
                <iframe id="blank"></iframe>
                <script>
                document.getElementById('blank').contentWindow.eval("legadoRssBridge.postMessage('blank')");
                setTimeout(function(){legadoRssBridge.postMessage('done')}, 1000);
                </script>
            """.trimIndent(), "text/html", "utf-8", null)
        }
        try {
            assertTrue("主框架消息超时", done.await(10, TimeUnit.SECONDS))
            assertEquals(1, accepted.get())
            assertTrue("至少一个子框架应实际发出请求", rejectedFrames.get() > 0)
        } finally {
            instrumentation.runOnMainSync {
                WebViewCompat.removeWebMessageListener(webView, "legadoRssBridge")
                webView.destroy()
            }
        }
    }

    companion object {
        private const val ORIGIN = "https://appassets.androidplatform.net"
    }
}
