package io.legado.app.ui.book.source.check

/**
 * 校源结果的增量统计器。按书源 URL 替换旧快照，避免每个事件都全量扫描结果列表。
 */
internal class CheckStatisticsAccumulator {
    private val results = mutableMapOf<String, CheckResult>()
    private var successCount = 0
    private var failedCount = 0
    private var timeoutCount = 0
    private var respondTimeSum = 0L

    /** 供量尺测试确认每次更新只处理一条结果。 */
    internal var updateCount: Int = 0
        private set

    fun record(result: CheckResult) {
        results.remove(result.sourceUrl)?.let(::removeContribution)
        results[result.sourceUrl] = result
        addContribution(result)
        updateCount++
    }

    fun clear() {
        results.clear()
        successCount = 0
        failedCount = 0
        timeoutCount = 0
        respondTimeSum = 0L
        updateCount = 0
    }

    fun snapshot(totalOverride: Int? = null): CheckStatistics {
        val totalCount = totalOverride ?: results.size
        return CheckStatistics(
            totalCount = totalCount,
            successCount = successCount,
            failedCount = failedCount,
            timeoutCount = timeoutCount,
            avgRespondTime = if (results.isEmpty()) 0 else respondTimeSum / results.size
        )
    }

    private fun addContribution(result: CheckResult) {
        if (result.isSuccess) successCount++ else failedCount++
        if (result.errorType == ErrorType.TIMEOUT) timeoutCount++
        respondTimeSum += result.respondTime
    }

    private fun removeContribution(result: CheckResult) {
        if (result.isSuccess) successCount-- else failedCount--
        if (result.errorType == ErrorType.TIMEOUT) timeoutCount--
        respondTimeSum -= result.respondTime
    }
}
