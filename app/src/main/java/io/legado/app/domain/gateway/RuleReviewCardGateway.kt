package io.legado.app.domain.gateway

import io.legado.app.domain.model.ReviewCardRequest
import io.legado.app.domain.model.ReviewCardResult

/** Uses only the supplied immutable draft snapshot; never saves or reloads a source from DB. */
fun interface RuleReviewCardGateway {
    suspend fun load(request: ReviewCardRequest): ReviewCardResult
}
