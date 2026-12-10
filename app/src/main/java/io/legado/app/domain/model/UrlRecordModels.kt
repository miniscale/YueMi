package io.legado.app.domain.model

import androidx.compose.runtime.Immutable

/** 记录页只保留当前100条窗口；详情使用同一不可变快照。 */
@Immutable
data class UrlRecordEntry(
    val id: Long,
    val url: String,
    val domain: String,
    val method: String,
    val sourceName: String?,
    val sourceUrl: String?,
    val timestamp: Long,
    val responseCode: Int,
    val duration: Long,
    val requestBody: String?,
    val errorMsg: String?
)

/** 各筛选项保持原查询的 null 代表全部语义。 */
data class UrlRecordFilter(
    val domain: String? = null,
    val sourceName: String? = null,
    val method: String? = null,
    val success: Boolean? = null,
    val keyword: String? = null
)

/** 严格小于此复合游标，避免同毫秒记录遗漏或重复。 */
data class UrlRecordCursor(val timestamp: Long, val id: Long)

data class UrlRecordPage(val records: List<UrlRecordEntry>, val total: Int)
