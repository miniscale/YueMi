package io.legado.app.domain.gateway

import io.legado.app.domain.model.BookCacheGroup
import kotlinx.coroutines.flow.Flow

/** 缓存选择页的分组数据契约。 */
interface BookCacheGroupGateway {
    /** 观察所有实际分组（含隐藏组），用于选择与计算未分组掩码。 */
    fun observeGroups(): Flow<List<BookCacheGroup>>
}
