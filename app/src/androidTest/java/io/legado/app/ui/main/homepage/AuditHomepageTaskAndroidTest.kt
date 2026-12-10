package io.legado.app.ui.main.homepage

import android.annotation.SuppressLint
import android.app.Application
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.help.coroutine.Coroutine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.*
import org.junit.Test

/** 真实VM、Main与任务表；不改用户模块配置、不发起测试网络请求。 */
@SuppressLint("RestrictedApi")
class AuditHomepageTaskAndroidTest {
    @Test
    fun synchronousCompletionAndReplacementDoNotLeaveOrRemoveAnotherTask() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val store = ViewModelStore()
        try {
            instrumentation.runOnMainSync {
                val vm = HomepageViewModel(instrumentation.targetContext.applicationContext as Application)
                store.put("audit-home", vm)
                val start = vm.javaClass.getDeclaredMethod("startLoad", String::class.java, kotlin.jvm.functions.Function2::class.java).apply { isAccessible = true }
                val table = vm.javaClass.getDeclaredField("loadJobs").apply { isAccessible = true }.get(vm) as Map<*, *>
                repeat(100) {
                    val block: suspend CoroutineScope.() -> Unit = {}
                    start.invoke(vm, "audit-sync", block) as Coroutine<*>
                }
                val wait: suspend CoroutineScope.() -> Unit = { awaitCancellation() }
                val old = start.invoke(vm, "audit-replace", wait) as Coroutine<*>
                val next = start.invoke(vm, "audit-replace", wait) as Coroutine<*>
                assertTrue(old.isCancelled)
                assertSame(next, table["audit-replace"])
                next.cancel()
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                val vm = store["audit-home"] as HomepageViewModel
                val table = vm.javaClass.getDeclaredField("loadJobs").apply { isAccessible = true }.get(vm) as Map<*, *>
                assertFalse(table.containsKey("audit-sync"))
                assertFalse(table.containsKey("audit-replace"))
            }
        } finally { instrumentation.runOnMainSync { store.clear() } }
    }
}
