package io.legado.app.service

/** 持久化的续执行元数据，刻意排除脚本、名称、请求头和凭据。 */
@androidx.annotation.Keep
internal data class AutoTaskPendingAttempt(val lastRunAt: Long, val attemptedAt: Long = 0, val retryAfter: Long = 0)

internal object AutoTaskContinuationPolicy {
    /** 移除已删除、已禁用或已由其他执行入口完成的任务。 */
    fun reconcile(
        pending: Map<String, AutoTaskPendingAttempt>,
        enabledLastRuns: Map<String, Long>,
        dueIds: Set<String>,
    ): Map<String, AutoTaskPendingAttempt> = linkedMapOf<String, AutoTaskPendingAttempt>().apply {
        pending.forEach { (id, attempt) ->
            if (enabledLastRuns[id] == attempt.lastRunAt) put(id, attempt)
        }
        dueIds.forEach { id ->
            enabledLastRuns[id]?.let { last -> putIfAbsent(id, AutoTaskPendingAttempt(last)) }
        }
    }

    /** 优先执行尚未开始的任务，再按中断尝试由早到晚排序，避免慢脚本让队尾任务长期得不到执行。 */
    fun orderedIds(pending: Map<String, AutoTaskPendingAttempt>): List<String> =
        pending.entries.sortedWith(compareBy({ it.value.attemptedAt }, { it.key })).map { it.key }
}

/** 同一个短生命周期服务再次收到 onStartCommand 时，这些限制不会重置。 */
internal object AutoTaskExecutionBudget {
    const val TASK_TIMEOUT_MS = 90_000L
    const val BATCH_BUDGET_MS = 120_000L
    const val SERVICE_BUDGET_MS = 150_000L
    const val WAKE_LOCK_MS = 155_000L

    fun remaining(createdAt: Long, now: Long): Long =
        (SERVICE_BUDGET_MS - (now - createdAt).coerceAtLeast(0)).coerceIn(0, SERVICE_BUDGET_MS)
}
