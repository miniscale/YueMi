package io.legado.app.data.repository

import io.legado.app.data.dao.BookGroupDao
import io.legado.app.data.entities.BookGroup
import io.legado.app.domain.gateway.BookCacheGroupGateway
import io.legado.app.domain.model.BookCacheGroup
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** 将书架分组转换为缓存选择页需要的轻量数据。 */
class BookCacheGroupRepository(
    private val bookGroupDao: BookGroupDao,
) : BookCacheGroupGateway {
    override fun observeGroups(): Flow<List<BookCacheGroup>> =
        bookGroupDao.flowAll().map { groups ->
            // 根分组是书架内部占位；「全部」由页面的 null 筛选项提供。
            groups.filterNot { it.groupId == BookGroup.IdRoot || it.groupId == BookGroup.IdAll }
                .map { BookCacheGroup(it.groupId, it.groupName) }
        }
}
