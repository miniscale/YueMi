package io.legado.app.web.mcp

import io.legado.app.help.coroutine.Coroutine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicReference

/** 同步 HTTP 边界最多运行四个请求，任务属于单次请求作用域，不在调用方线程执行工具。 */
internal object McpExecution {
    private val permits = Semaphore(4)
    /** 不属于监听实例的内部调用使用独立的一次性执行会话。 */
    fun <T> request(block: suspend () -> T): T = Session().request(block)

    /** 每个监听实例拥有独立会话；登记和关闭共享同一把锁，旧实例不得取消新实例。 */
    class Session {
        private val lock = Any()
        private var closed = false
        private val activeScopes = mutableSetOf<CoroutineScope>()

        /** 先禁止后续登记，再取消此实例已经登记的请求，关闭操作可重复调用。 */
        fun close() {
            val scopes = synchronized(lock) {
                closed = true
                activeScopes.toList()
            }
            scopes.forEach { it.cancel() }
        }

        /** 外层期限略大于 120 秒；未完成的取消任务仍占用全局预算，避免积压脚本。 */
        fun <T> request(block: suspend () -> T): T {
            check(permits.tryAcquire()) { "MCP request capacity exceeded" }
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val accepted = synchronized(lock) {
                if (closed) false else { activeScopes.add(scope); true }
            }
            if (!accepted) {
                scope.cancel()
                permits.release()
                error("MCP execution session is closed")
            }
            val latch = CountDownLatch(1)
            val outcome = AtomicReference<Result<T>?>(null)
            val task = Coroutine.async(scope, Dispatchers.IO, CoroutineStart.LAZY, Dispatchers.IO) {
                block()
            }.onSuccess { outcome.set(Result.success(it)) }
                .onError { outcome.set(Result.failure(it)) }
            task.invokeOnCompletion { cause ->
                if (cause != null) outcome.compareAndSet(null, Result.failure(cause))
                synchronized(lock) { activeScopes.remove(scope) }
                permits.release()
                latch.countDown()
            }
            try {
                task.start()
                if (!latch.await(130, TimeUnit.SECONDS)) throw TimeoutException("MCP request timed out")
                return requireNotNull(outcome.get()) { "MCP request completed without result" }.getOrThrow()
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw e
            } finally {
                scope.cancel()
            }
        }
    }
}
