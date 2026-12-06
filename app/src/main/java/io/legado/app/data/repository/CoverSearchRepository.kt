package io.legado.app.data.repository

import io.legado.app.data.dao.BookSourceDao
import io.legado.app.data.dao.SearchBookDao
import io.legado.app.data.entities.SearchBook
import io.legado.app.domain.gateway.CoverSearchCandidate
import io.legado.app.domain.gateway.CoverSearchGateway
import io.legado.app.domain.gateway.CoverSearchSnapshot
import io.legado.app.model.webBook.WebBook

/** 统一解析有效分组，保证缓存和网络书源使用同一个分组快照。调用方在 IO 上执行。 */
class CoverSearchRepository(
    private val bookSourceDao: BookSourceDao,
    private val searchBookDao: SearchBookDao,
) : CoverSearchGateway {
    override fun observeGroups() = bookSourceDao.flowEnabledGroups()

    override suspend fun load(name: String, author: String, group: String): CoverSearchSnapshot {
        val grouped = if (group.isBlank()) emptyList() else bookSourceDao.getEnabledPartByGroup(group)
        val effectiveGroup = if (grouped.isEmpty()) "" else group
        val sources = if (effectiveGroup.isEmpty()) bookSourceDao.allEnabledPart else grouped
        return CoverSearchSnapshot(
            effectiveGroup,
            sources.map { it.bookSourceUrl },
            searchBookDao.getEnableHasCover(name, author, effectiveGroup).map { it.toCandidate() },
        )
    }

    override suspend fun search(sourceUrl: String, name: String, author: String): CoverSearchCandidate? {
        val source = bookSourceDao.getBookSource(sourceUrl) ?: return null
        if (source.getSearchRule().coverUrl.isNullOrBlank()) return null
        val result = WebBook.searchBookAwait(source, name, shouldBreak = { it > 0 })
            .firstOrNull() ?: return null
        if (result.name != name || result.author != author || result.coverUrl.isNullOrEmpty()) return null
        searchBookDao.insert(result)
        return result.toCandidate()
    }

    private fun SearchBook.toCandidate() = CoverSearchCandidate(
        origin, originName, coverUrl.orEmpty(), originOrder, bookUrl, variable,
    )
}
