package io.legado.app.domain.gateway

/** 首页条目类型解析，查询实现负责离开 UI 线程。 */
interface HomepageEntryGateway {
    suspend fun isRssArticle(origin: String): Boolean
}
