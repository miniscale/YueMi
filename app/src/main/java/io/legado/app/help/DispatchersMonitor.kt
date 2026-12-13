package io.legado.app.help

import io.legado.app.help.config.AppConfig
import io.legado.app.utils.LogUtils
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers.Default
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

/**
 * 日志开启时检查 IO、Default 和 Main 调度器是否长时间无法执行任务。
 * 每个目标只保留一个探针，堵塞时按原有间隔报告；重新初始化会取消旧监控。
 */
object DispatchersMonitor {

    private const val TAG = "DispatchersMonitor"

    private val dispatcher by lazy {
        Executors.newSingleThreadExecutor {
            Thread(it, TAG)
        }.asCoroutineDispatcher()
    }

    private val scope = CoroutineScope(dispatcher)

    fun init() {
        scope.coroutineContext.cancelChildren()
        if (!AppConfig.recordLog) {
            return
        }
        monitor(IO)
        monitor(Default)
        monitor(Main)
    }

    private fun monitor(dispatcher: CoroutineDispatcher) {
        scope.launch {
            monitorDispatcher(dispatcher) {
                LogUtils.d(TAG, "Dispatcher $dispatcher is timed out waiting for for 5000ms.")
            }
        }
    }

}

/** 监测目标调度器是否及时执行探针；独立入口便于验证堵塞和恢复路径。 */
@OptIn(ExperimentalCoroutinesApi::class)
internal suspend fun monitorDispatcher(
    dispatcher: CoroutineDispatcher,
    onTimeout: () -> Unit,
) = coroutineScope {
    while (isActive) {
        val probe = launch {
            withContext(dispatcher) {
                delay(3000)
            }
        }
        try {
            // 超时只报告同一探针，堵塞期间继续等待，避免向目标队列不断追加任务。
            while (isActive) {
                val completed = select {
                    probe.onJoin { true }
                    onTimeout(5000) {
                        onTimeout()
                        false
                    }
                }
                if (completed) break
            }
        } finally {
            probe.cancel()
        }
    }
}
