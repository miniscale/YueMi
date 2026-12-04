package io.legado.app.ui.debug

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

private const val REGEX_SLOT_RETRY_MS = 100L

/**
 * 为正则调试页面提供单个不排队的工作槽。
 *
 * 取消 `withContext` 不会终止原生 ICU 调用，因此即使调用方已取消，也必须等实际工作返回后才能释放工作槽。
 * 后续请求仅以可取消的方式等待工作槽；前一次调用仍在运行时，不会再派发新的原生工作。
 */
internal class RegexTestExecutor(
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default
) {
    private val slot = Mutex()

    /**
     * 等待可用工作槽后，在指定调度器上执行 [block]；等待通过可取消的延迟轮询完成。
     * [block] 应在可中断的位置调用传入的取消检查；该检查不能强行中断原生调用。
     * 工作返回或抛错后总会释放槽位；调用方取消时仍须等同步原生工作实际结束。
     */
    suspend fun <T> execute(block: (checkCancellation: () -> Unit) -> T): T {
        currentCoroutineContext().ensureActive()
        while (!slot.tryLock()) {
            delay(REGEX_SLOT_RETRY_MS)
        }
        try {
            return withContext(dispatcher) {
                val context = currentCoroutineContext()
                context.ensureActive()
                block { context.ensureActive() }
            }
        } finally {
            slot.unlock()
        }
    }
}

// 在不同组合和页面实例间共享，避免页面导航时累积原生工作线程。
internal val sharedRegexTestExecutor = RegexTestExecutor()
