@file:Suppress("unused")

package io.legado.app.utils

import android.os.Build.VERSION.SDK_INT
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.launch

/** 缓存主线程 Looper，避免重复获取时的同步开销。 */
private val mainLooper: Looper = Looper.getMainLooper()

private val mainThread: Thread = mainLooper.thread

val isMainThread: Boolean get() = mainThread === Thread.currentThread()

/**
 * 创建主线程 Handler：API 28 起直接创建异步实例，旧版本尝试反射异步构造器。
 * 仅在找不到该构造器时回退为普通 Handler；其他反射异常仍向调用方传播。
 */
fun buildMainHandler(): Handler {
    return if (SDK_INT >= 28) Handler.createAsync(mainLooper) else try {
        Handler::class.java.getDeclaredConstructor(
            Looper::class.java,
            Handler.Callback::class.java,
            Boolean::class.javaPrimitiveType // 异步消息标志
        ).newInstance(mainLooper, null, true)
    } catch (ignored: NoSuchMethodException) {
        // 隐藏构造器不存在时，回退为普通主线程 Handler。
        Handler(mainLooper)
    }
}

private val mainHandler by lazy { buildMainHandler() }

/** 主线程调用时立即执行，否则将任务提交到主线程队列。 */
fun runOnUI(function: () -> Unit) {
    if (isMainThread) {
        function()
    } else {
        mainHandler.post(function)
    }
}

/**
 * 主线程调用时在当前作用域的 Dispatchers.IO 中启动任务；其他线程调用时原地执行。
 * 非主线程分支不检查作用域是否取消，也不保证当前线程属于 IO 调度器。
 */
fun CoroutineScope.runOnIO(function: () -> Unit) {
    if (isMainThread) {
        launch(IO) {
            function()
        }
    } else {
        function()
    }
}