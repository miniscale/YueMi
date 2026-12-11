package io.legado.app.service

import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * MCP 专用监听器所有权队列。
 *
 * 所有 Service 实例共用同一串行 IO 队列；每个实例持有独立 [Session]。
 * 主线程关闭 Session 时仅失效令牌并排队收尾，因此不会等待正在绑定的 socket。
 * 新实例绑定前先关闭旧所有者；晚完成的候选若已过期，也在同一队列立即关闭。
 * 默认工作线程空闲后自动退出，未借用会被 Service 销毁取消的 lifecycleScope。
 */
internal class McpListenerLifecycle(private val executor: Executor = defaultExecutor()) {

    internal interface Listener {
        fun start()
        fun stop()
    }

    // 这两个字段只在串行 executor 中访问。
    private var owner: Session? = null
    private var listener: Listener? = null

    fun openSession(): Session = Session()

    internal inner class Session {
        private val generation = AtomicInteger()
        private val closed = AtomicBoolean()

        fun currentToken(): Int = generation.get()

        fun isCurrent(token: Int): Boolean = !closed.get() && token == generation.get()

        /** 回调在 IO 队列执行；切回主线程发布状态前仍须调用 [isCurrent] 再次校验。 */
        fun start(
            create: () -> Listener,
            onStarted: (Int) -> Unit,
            onError: (Int, Throwable) -> Unit,
        ) {
            val token = generation.incrementAndGet()
            executor.execute {
                if (!isCurrent(token)) return@execute
                try {
                    closeListener()
                    if (!isCurrent(token)) return@execute
                    val candidate = create()
                    try {
                        candidate.start()
                    } catch (error: Throwable) {
                        try {
                            candidate.stop()
                        } catch (closeError: Throwable) {
                            error.addSuppressed(closeError)
                        }
                        throw error
                    }
                    if (!isCurrent(token)) {
                        candidate.stop()
                        return@execute
                    }
                    listener = candidate
                    owner = this
                    onStarted(token)
                } catch (error: Throwable) {
                    onError(token, error)
                }
            }
        }

        /** 地址读取也走同一 IO 队列，关闭后的排队任务无需再执行。 */
        fun execute(task: (Int) -> Unit) {
            val token = currentToken()
            executor.execute {
                if (isCurrent(token)) task(token)
            }
        }

        /** 即刻禁止后续发布，资源关闭可靠排队，不依赖 Android 生命周期协程。 */
        fun close(onError: (Throwable) -> Unit) {
            if (!closed.compareAndSet(false, true)) return
            generation.incrementAndGet()
            executor.execute {
                if (owner === this) {
                    try {
                        closeListener()
                    } catch (error: Throwable) {
                        onError(error)
                    }
                }
            }
        }
    }

    private fun closeListener() {
        listener?.stop()
        listener = null
        owner = null
    }

    private companion object {
        fun defaultExecutor(): Executor = ThreadPoolExecutor(
            1,
            1,
            30L,
            TimeUnit.SECONDS,
            LinkedBlockingQueue<Runnable>(),
            { task -> Thread(task, "AppTag.McpService") },
        ).apply { allowCoreThreadTimeOut(true) }
    }
}
