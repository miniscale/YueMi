package io.legado.app.service

import io.legado.app.constant.AppLog
import io.legado.app.utils.externalCache
import splitties.init.appCtx
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 始终记录且仅保存在本地的生命周期元数据，与可选的完整调试日志和 HTTP 日志分开。
 * 禁止向此接口传入脚本、Cookie、请求头、响应内容或异常消息。
 * 文件 IO 和 AppLog 日志写入由同一个守护线程执行，不占用服务主线程。
 */
internal object AutoTaskDiagnostics {
    private val queue = AutoTaskDiagnosticQueue()
    private val started = AtomicBoolean()
    private val journal by lazy {
        // 复用“关于”页面“保存日志”功能已收集的日志目录。
        AutoTaskDiagnosticJournal(File(appCtx.externalCache, "logs"))
    }

    fun record(serviceId: String, event: String, details: String) {
        runCatching {
            val line = AutoTaskDiagnosticJournal.format(serviceId, event, details, System.currentTimeMillis())
            queue.offer(line)
            if (started.compareAndSet(false, true)) {
                try {
                    Thread(::writeLoop, "AutoTaskDiagnostics").apply { isDaemon = true }.start()
                } catch (error: Throwable) {
                    started.set(false)
                    throw error
                }
            }
        }
        // 诊断失败不得中止定时任务或导致任务失败，存储空间耗尽时也不例外。
    }

    private fun writeLoop() {
        while (true) {
            val line = try {
                queue.take()
            } catch (_: InterruptedException) {
                continue
            }
            val saved = runCatching { journal.append(line) }.getOrDefault(false)
            runCatching {
                AppLog.put(if (saved) line else "$line journalWriteFailed=true")
            }
        }
    }
}
