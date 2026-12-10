package io.legado.app.help

import android.annotation.SuppressLint
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.annotation.Keep
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** 在真实WebView Provider的JavaScript桥上验证门面，不以JVM直接调用代替。 */
@RunWith(AndroidJUnit4::class)
class ScriptCacheWebViewAndroidTest {
    @SuppressLint("SetJavaScriptEnabled")
    @Test
    fun sharedRoundTripWorksButPrivateReadWriteAndDeleteReject() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val id = UUID.randomUUID().toString()
        val shared = "audit-web-$id"
        val privateKey = "loginHeader_https://audit-web-$id.invalid/"
        val result = WebResult()
        var view: WebView? = null
        CacheManager.put(privateKey, "synthetic-private")
        try {
            instrumentation.runOnMainSync {
                view = WebView(instrumentation.targetContext).apply {
                    settings.javaScriptEnabled = true
                    addJavascriptInterface(SourceWebCacheManager("https://audit.invalid/"), "cache")
                    addJavascriptInterface(result, "auditResult")
                    loadDataWithBaseURL("https://audit.invalid/", """
                        <script>
                        var r={};
                        try {
                          cache.put('$shared','shared-ok');
                          r.shared = cache.get('$shared') === 'shared-ok';
                          ['get','delete','put'].forEach(function(name) {
                            try { if(name==='put') cache.put('$privateKey','tamper'); else cache[name]('$privateKey'); r[name]=false; }
                            catch(e) { r[name]=true; }
                          });
                        } catch(e) { r.error=String(e); }
                        auditResult.done(JSON.stringify(r));
                        </script>
                    """.trimIndent(), "text/html", "utf-8", null)
                }
            }
            assertTrue("WebView JavaScript bridge timed out", result.latch.await(20, TimeUnit.SECONDS))
            val json = JSONObject(result.value.get())
            assertFalse(json.toString(), json.has("error"))
            for (key in listOf("shared", "get", "delete", "put")) assertTrue(json.toString(), json.getBoolean(key))
            assertEquals("synthetic-private", CacheManager.get(privateKey, true))
        } finally {
            instrumentation.runOnMainSync { view?.destroy() }
            CacheManager.delete(shared)
            CacheManager.delete(privateKey)
        }
    }

    @Keep
    class WebResult {
        val latch = CountDownLatch(1)
        val value = AtomicReference<String>()
        @JavascriptInterface fun done(json: String) { value.set(json); latch.countDown() }
    }
}
