package io.legado.app.ui.source

import android.annotation.SuppressLint
import android.app.Application
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.data.appDb
import io.legado.app.ui.replace.ReplaceRuleContentSearchViewModel
import io.legado.app.ui.book.read.config.SpeakEngineContentSearchViewModel
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** 使用真实VM/Main调度与只读DAO；不修改用户规则，不以成功读取代替失败UI回归。 */
@SuppressLint("RestrictedApi")
class AuditSearchReadAndroidTest {
    @Test
    fun realRuleAndEngineReadsReturnExactlyOnceOnMain() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as Application
        val expectedRules = appDb.replaceRuleDao.all.map { it.id }.toSet()
        val expectedEngines = appDb.httpTTSDao.all.map { it.id }.toSet()
        val stores = ViewModelStore()
        val done = CountDownLatch(2)
        val error = AtomicReference<Throwable>()
        val rules = AtomicReference<Set<Long>>()
        val engines = AtomicReference<Set<Long>>()
        val count = java.util.concurrent.atomic.AtomicInteger()
        try {
            instrumentation.runOnMainSync {
                val first = ReplaceRuleContentSearchViewModel(app)
                val second = SpeakEngineContentSearchViewModel(app)
                stores.put("rules", first)
                stores.put("engines", second)
                first.loadRules(true, { error.set(it); done.countDown() }) {
                    assertEquals(android.os.Looper.getMainLooper(), android.os.Looper.myLooper())
                    rules.set(it.map { item -> item.id }.toSet()); count.incrementAndGet(); done.countDown()
                }
                second.loadEngines({ error.set(it); done.countDown() }) {
                    assertEquals(android.os.Looper.getMainLooper(), android.os.Looper.myLooper())
                    engines.set(it.map { item -> item.id }.toSet()); count.incrementAndGet(); done.countDown()
                }
            }
            assertTrue(done.await(15, TimeUnit.SECONDS))
            assertNull(error.get())
            assertEquals(expectedRules, rules.get())
            assertEquals(expectedEngines, engines.get())
            assertEquals(2, count.get())
        } finally { instrumentation.runOnMainSync { stores.clear() } }
    }
}
