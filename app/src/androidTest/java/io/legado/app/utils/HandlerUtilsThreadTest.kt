package io.legado.app.utils

import android.os.Looper
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** 验证调度边界的真实线程与同步时序，避免注解和运行行为脱节。 */
class HandlerUtilsThreadTest {
    @Test
    fun mainThreadCallerRunsCallbackBeforeReturning() {
        val callbackThread = AtomicReference<Thread>()
        var completedBeforeReturn = false
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            var completed = false
            runOnUI {
                callbackThread.set(Thread.currentThread())
                completed = true
            }
            completedBeforeReturn = completed
        }
        assertTrue("主线程调用必须保持同步执行", completedBeforeReturn)
        assertSame(Looper.getMainLooper().thread, callbackThread.get())
    }

    @Test
    fun backgroundCallerDispatchesCallbackToMainThread() {
        val mainThread = Looper.getMainLooper().thread
        assertNotSame(mainThread, Thread.currentThread())
        val completed = CountDownLatch(1)
        val callbackThread = AtomicReference<Thread>()

        runOnUI {
            callbackThread.set(Thread.currentThread())
            completed.countDown()
        }

        assertTrue("后台提交的回调必须执行", completed.await(5, TimeUnit.SECONDS))
        assertSame(mainThread, callbackThread.get())
    }
}
