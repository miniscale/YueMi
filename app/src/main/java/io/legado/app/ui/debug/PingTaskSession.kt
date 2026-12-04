package io.legado.app.ui.debug

import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * 在 UI 线程管理当前调试任务的归属，供 Ping 及 HTTP 调试页面复用。
 * 取消时先清除归属，即使不可中断的网络操作稍后才返回，旧任务也不能更新新会话的界面。
 */
internal class PingTaskSession {
    private var job: Job? = null

    fun cancel() {
        val previous = job
        job = null
        previous?.cancel()
    }

    fun launch(scope: CoroutineScope, block: suspend CoroutineScope.() -> Unit) {
        cancel()
        // 延迟启动以便先登记任务归属，避免立即调度的作用域在登记前就执行或结束任务。
        val next = scope.launch(start = CoroutineStart.LAZY, block = block)
        job = next
        next.start()
    }

    fun isCurrent(context: CoroutineContext): Boolean {
        val current = job
        return current != null && current.isActive && context[Job] === current
    }
}
