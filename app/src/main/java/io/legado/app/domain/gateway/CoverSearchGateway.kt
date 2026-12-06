package io.legado.app.domain.gateway

import kotlinx.coroutines.flow.Flow

/** 换封面页面的数据契约，不向界面暴露 Room Entity。 */
interface CoverSearchGateway {
    fun observeGroups(): Flow<List<String>>
    suspend fun load(name: String, author: String, group: String): CoverSearchSnapshot
    suspend fun search(sourceUrl: String, name: String, author: String): CoverSearchCandidate?
}

data class CoverSearchCandidate(
    val origin: String,
    val originName: String,
    val coverUrl: String,
    val originOrder: Int,
    val bookUrl: String,
    val variable: String?,
)

data class CoverSearchSnapshot(
    val group: String,
    val sourceUrls: List<String>,
    val covers: List<CoverSearchCandidate>,
)
