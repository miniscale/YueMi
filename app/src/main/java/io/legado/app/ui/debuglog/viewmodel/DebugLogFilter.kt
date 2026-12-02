package io.legado.app.ui.debuglog.viewmodel

import io.legado.app.model.debug.DebugCategory
import io.legado.app.model.debug.DebugEvent
import io.legado.app.model.debug.FlowLogItem
import io.legado.app.model.debug.FlowStage
import io.legado.app.model.debug.SourceSubCategory
import io.legado.app.model.debug.SourceType

/** 可见列表与导出共用筛选条件，避免两条路径随功能扩展产生差异。 */
internal object DebugLogFilter {
    fun events(
        logs: List<DebugEvent>,
        category: DebugCategory,
        subCategory: SourceSubCategory?,
        query: String?
    ): List<DebugEvent> {
        return logs.filter { log ->
            val matchesCategory = when (category) {
                DebugCategory.ALL -> true
                DebugCategory.SOURCE -> log.category == DebugCategory.SOURCE ||
                    log.category == DebugCategory.RULE
                else -> log.category == category
            }
            val matchesSubCategory = subCategory == null ||
                (category != DebugCategory.SOURCE && category != DebugCategory.RSS) ||
                log.subCategory == subCategory
            matchesCategory && matchesSubCategory && (query.isNullOrBlank() ||
                log.message.contains(query, ignoreCase = true) ||
                log.detail?.contains(query, ignoreCase = true) == true ||
                log.url?.contains(query, ignoreCase = true) == true ||
                log.sourceName?.contains(query, ignoreCase = true) == true)
        }
    }

    /** SOURCE 包含 RULE，分类汇总只遍历一次日志。 */
    fun categoryCounts(logs: List<DebugEvent>): Map<DebugCategory, Int> {
        val counts = DebugCategory.entries.associateWith { 0 }.toMutableMap()
        counts[DebugCategory.ALL] = logs.size
        logs.forEach { log ->
            if (log.category != DebugCategory.ALL) {
                counts[log.category] = counts.getValue(log.category) + 1
            }
            if (log.category == DebugCategory.RULE) {
                counts[DebugCategory.SOURCE] = counts.getValue(DebugCategory.SOURCE) + 1
            }
        }
        return counts
    }

    fun flows(
        logs: List<FlowLogItem>,
        category: DebugCategory,
        stage: FlowStage?,
        query: String?
    ): List<FlowLogItem> {
        return logs.filter { log ->
            val matchesCategory = when (category) {
                DebugCategory.SOURCE -> log.sourceType == SourceType.BOOK
                DebugCategory.RSS -> log.sourceType == SourceType.RSS
                else -> true
            }
            matchesCategory && (stage == null || log.stage == stage) &&
                (query.isNullOrBlank() ||
                    log.message.contains(query, ignoreCase = true) ||
                    log.detail?.contains(query, ignoreCase = true) == true ||
                    log.url?.contains(query, ignoreCase = true) == true ||
                    log.sourceName?.contains(query, ignoreCase = true) == true ||
                    log.rule?.contains(query, ignoreCase = true) == true ||
                    log.result?.contains(query, ignoreCase = true) == true)
        }
    }
}
