package io.legado.app.data.repository

import io.legado.app.data.dao.UrlRecordDao
import io.legado.app.data.entities.UrlRecord
import io.legado.app.domain.gateway.UrlRecordGateway
import io.legado.app.domain.model.UrlRecordCursor
import io.legado.app.domain.model.UrlRecordEntry
import io.legado.app.domain.model.UrlRecordFilter
import io.legado.app.domain.model.UrlRecordPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** 把持久化实体限制在数据层；每次失效只映射100条窗口，不累积历史页。 */
class UrlRecordRepository(private val dao: UrlRecordDao) : UrlRecordGateway {
    override fun observePage(filter: UrlRecordFilter, before: UrlRecordCursor?): Flow<UrlRecordPage> =
        dao.flowFilterPage(
            filter.domain, filter.sourceName, filter.method, filter.success, filter.keyword,
            before?.timestamp, before?.id, UrlRecordGateway.PAGE_SIZE
        ).map { records ->
            UrlRecordPage(
                records.map { it.toEntry() },
                dao.countFiltered(filter.domain, filter.sourceName, filter.method, filter.success, filter.keyword)
            )
        }.flowOn(Dispatchers.IO)

    override fun observeDomains(): Flow<List<String>> = dao.flowAllDomains()
    override fun observeSourceNames(): Flow<List<String>> = dao.flowAllSourceNames()
    override fun observeMethods(): Flow<List<String>> = dao.flowAllMethods()

    override suspend fun clearAll(): Int = withContext(Dispatchers.IO) { dao.deleteAll() }
    override suspend fun deleteBefore(timestamp: Long): Int = withContext(Dispatchers.IO) {
        dao.deleteOldRecords(timestamp)
    }
    override suspend fun countBefore(timestamp: Long): Int = withContext(Dispatchers.IO) {
        dao.getOldRecordsCount(timestamp)
    }

    private fun UrlRecord.toEntry() = UrlRecordEntry(
        id, url, domain, method, sourceName, sourceUrl, timestamp, responseCode, duration,
        requestBody, errorMsg
    )
}
