package io.legado.app.web.mcp

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit

/** 两种原生调试器共用有界日志窗口；错误终态不能被后续完成通知覆盖。 */
internal class McpDebugCapture {
    private val signal = CompletableDeferred<Unit>()
    private val messages = ArrayList<String>()
    @Volatile var failed = false
        private set
    @Volatile var truncated = false
        private set
    val done: Boolean get() = signal.isCompleted

    @Synchronized
    fun record(state: Int, message: String) {
        if (state !in arrayOf(10, 20, 30, 40)) {
            if (messages.size < 100) messages.add(message.take(4096)) else truncated = true
            if (message.length > 4096) truncated = true
        }
        if (state == -1) failed = true
        if (state == -1 || state == 1000) signal.complete(Unit)
    }

    @Synchronized
    fun snapshot(): List<String> = messages.toList()

    suspend fun await(nanos: Long) {
        withTimeoutOrNull(TimeUnit.NANOSECONDS.toMillis(nanos.coerceAtLeast(0)).coerceAtLeast(1)) { signal.await() }
    }
}
