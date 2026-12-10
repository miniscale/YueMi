package io.legado.app.domain.gateway

import io.legado.app.domain.model.UrlRecordCursor
import io.legado.app.domain.model.UrlRecordFilter
import io.legado.app.domain.model.UrlRecordPage
import kotlinx.coroutines.flow.Flow

/** 记录窗口与筛选数据的契约；取消订阅即停止数据库观察。 */
interface UrlRecordGateway {
    fun observePage(filter: UrlRecordFilter, before: UrlRecordCursor?): Flow<UrlRecordPage>
    fun observeDomains(): Flow<List<String>>
    fun observeSourceNames(): Flow<List<String>>
    fun observeMethods(): Flow<List<String>>
    suspend fun clearAll(): Int
    suspend fun deleteBefore(timestamp: Long): Int
    suspend fun countBefore(timestamp: Long): Int

    companion object {
        const val PAGE_SIZE = 100
    }
}
