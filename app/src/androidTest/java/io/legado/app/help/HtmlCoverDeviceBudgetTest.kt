package io.legado.app.help.glide

import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.constant.PreferKey
import io.legado.app.help.config.CoverHtmlTemplateConfig
import io.legado.app.utils.defaultSharedPreferences
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** 真机生产WebView渲染50张封面，比较旧50项策略与新字节预算的实际保留量，不冒充滚动帧率。 */
@RunWith(AndroidJUnit4::class)
class HtmlCoverDeviceBudgetTest {
    @Test
    fun fiftyRealWebViewCoversStayWithinByteBudgetAndTrimWithoutRecyclingDisplayedImages(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.defaultSharedPreferences
        val existed = prefs.contains(PreferKey.coverHtmlEnable)
        val enabled = prefs.getBoolean(PreferKey.coverHtmlEnable, false)
        val templates = CoverHtmlTemplateConfig.templateList
        val original = templates.toList()
        val token = UUID.randomUUID().toString()
        val oldFiftyItems = mutableListOf<Bitmap>()
        val durations = mutableListOf<Long>()
        try {
            templates.clear()
            templates.add(CoverHtmlTemplateConfig.Template(id = "audit-$token", name = "audit", htmlCode = "<html><body><h1>{{bookName}}</h1><p>{{author}}</p></body></html>", isSelected = true))
            assertTrue(prefs.edit().putBoolean(PreferKey.coverHtmlEnable, true).commit())
            HtmlCoverRenderer.clearCache()
            for (index in 1..50) {
                val started = System.nanoTime()
                val bitmap = HtmlCoverRenderer.load("audit-$token-$index", "author-$index")
                durations.add((System.nanoTime() - started) / 1_000_000)
                assertNotNull("Real WebView render $index failed", bitmap)
                assertEquals(600, bitmap!!.width)
                assertEquals(900, bitmap.height)
                oldFiftyItems.add(bitmap)
            }
            val delegate = HtmlCoverRenderer::class.java.getDeclaredField("cacheDelegate").apply { isAccessible = true }.get(HtmlCoverRenderer) as Lazy<*>
            val cache = delegate.value as HtmlCoverCache<*, *>
            val budget = htmlCoverCacheBudget(Runtime.getRuntime().maxMemory())
            val retained = cache.sizeBytes()
            val oldRetained = oldFiftyItems.sumOf { it.allocationByteCount.toLong() }
            assertTrue(retained <= budget)
            assertTrue("This device must demonstrate the 50-item over-retention", oldRetained > retained)
            assertSame(oldFiftyItems.last(), HtmlCoverRenderer.load("audit-$token-50", "author-50"))
            HtmlCoverRenderer.trimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
            assertTrue(cache.sizeBytes() <= budget / 2)
            HtmlCoverRenderer.trimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
            assertEquals(0, cache.sizeBytes())
            assertTrue(oldFiftyItems.none { it.isRecycled })
            val p95 = durations.sorted()[(durations.size * 95 / 100).coerceAtMost(durations.lastIndex)]
            Log.i(TAG, "PASS fiftyRealRenders old50Bytes=$oldRetained currentRetainedBytes=$retained budgetBytes=$budget heapMax=${Runtime.getRuntime().maxMemory()} renderP95Ms=$p95 trimBytes=${cache.sizeBytes()}; render latency is not UI frame latency")
        } finally {
            HtmlCoverRenderer.clearCache()
            oldFiftyItems.forEach { if (!it.isRecycled) it.recycle() }
            templates.clear()
            templates.addAll(original)
            val editor = prefs.edit()
            if (existed) editor.putBoolean(PreferKey.coverHtmlEnable, enabled) else editor.remove(PreferKey.coverHtmlEnable)
            assertTrue(editor.commit())
        }
    }
    companion object { private const val TAG = "AppTag.HtmlCoverDeviceBudgetTest" }
}
