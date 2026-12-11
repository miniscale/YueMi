package io.legado.app.data.repository

import io.legado.app.data.dao.RssSourceDao
import io.legado.app.domain.gateway.HomepageEntryGateway
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 构造注入来源 DAO，避免组合阶段等待数据库。 */
class HomepageEntryRepository(private val rssSourceDao: RssSourceDao) : HomepageEntryGateway {
    override suspend fun isRssArticle(origin: String): Boolean = withContext(Dispatchers.IO) {
        rssSourceDao.has(origin)
    }
}
