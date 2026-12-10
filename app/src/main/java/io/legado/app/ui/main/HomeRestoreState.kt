package io.legado.app.ui.main

import io.legado.app.help.storage.RestoreItemResult
import io.legado.app.help.storage.RestoreItemStatus
import io.legado.app.help.storage.RestoreResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * 主页恢复状态机：防止重复提交，保留结构化结果，失败或取消后仍可重试。
 * 入口由主线程调用；宿主注入自身的任务启动器，不创建独立作用域。
 * [publish] 始终在主线程边界执行，测试可替换调度器而无需 Android 运行时。
 */
internal class HomeRestoreState(
    private val launchTask: (suspend () -> Unit) -> Unit,
    private val publish: (RestoreResult?) -> Unit,
    private val reportError: (Exception) -> Unit,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
) {
    private var running = false
    private var result: RestoreResult? = null

    fun dismiss() {
        updateResult(null)
    }

    /** 工作成功后发布完整结果；重试失败或取消保留原会话，不把取消算作业务错误。 */
    fun start(action: suspend () -> RestoreResult) {
        if (running) return
        running = true
        val previous = result
        updateResult(null)
        launchTask {
            var terminal = previous
            try {
                terminal = action()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                reportError(error)
                terminal = previous ?: RestoreResult(listOf(
                    RestoreItemResult("restore", RestoreItemStatus.Failure, error),
                ))
            } finally {
                // 取消也必须归还互斥标记；尚未产生新终态时恢复原结果供下次重试。
                withContext(NonCancellable + mainDispatcher) {
                    running = false
                    updateResult(terminal)
                }
            }
        }
    }

    private fun updateResult(value: RestoreResult?) {
        result = value
        publish(value)
    }
}
