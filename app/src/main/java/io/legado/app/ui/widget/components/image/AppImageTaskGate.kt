package io.legado.app.ui.widget.components.image

import java.util.concurrent.Executor
import kotlinx.coroutines.CompletableDeferred

/**
 * 跟踪 SSIV 完整的后台 Runnable，包括文件初始化及解码器外层读锁的持有期。
 * 任务在锁内登记后才提交；Main 线程关闭入口时不等待，由文件租约持有方等待已接收任务结束。
 * 关闭后静默丢弃迟到回调的新任务；底层执行器拒绝提交时会撤销计数并继续抛出异常。
 */
internal class AppImageTaskGate(private val executor: Executor) : Executor {
    private val lock = Any()
    private var closed = false
    private var pending = 0
    private val drained = CompletableDeferred<Unit>()

    override fun execute(command: Runnable) {
        synchronized(lock) {
            if (closed) return
            pending++
        }
        try {
            executor.execute {
                try { command.run() } finally { completed() }
            }
        } catch (error: java.util.concurrent.RejectedExecutionException) {
            completed()
            throw error
        }
    }

    fun close() {
        synchronized(lock) {
            closed = true
            if (pending == 0) drained.complete(Unit)
        }
    }

    suspend fun awaitDrained() { drained.await() }

    private fun completed() {
        synchronized(lock) {
            pending--
            if (closed && pending == 0) drained.complete(Unit)
        }
    }
}
