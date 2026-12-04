package io.legado.app.domain.gateway

import io.legado.app.domain.model.ReviewCardSavedDraft

/** 用于恢复的私有存储，绝不使用书源数据库。调用在 IO 上执行。 */
interface ReviewCardDraftStorage {
    suspend fun restore(): ReviewCardSavedDraft?
    suspend fun save(draft: ReviewCardSavedDraft)
    suspend fun clear()
    /** 书源或账号上下文冲突后，显式丢弃旧书源快照。 */
    suspend fun useCurrentSource()
}
