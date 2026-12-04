package io.legado.app.domain.gateway

import io.legado.app.domain.model.ReviewCardRequest
import io.legado.app.domain.model.ReviewCardResult

/** 仅使用传入的不可变草稿快照；绝不保存书源或从数据库重新加载书源。 */
fun interface RuleReviewCardGateway {
    suspend fun load(request: ReviewCardRequest): ReviewCardResult
}
