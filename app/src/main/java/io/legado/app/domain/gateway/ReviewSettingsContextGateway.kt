package io.legado.app.domain.gateway

import io.legado.app.domain.model.ReviewSettingsContext
import io.legado.app.domain.model.ReviewSettingsIdentity

/** 仅解析本地存储的身份与能力；绝不执行书源规则。 */
fun interface ReviewSettingsContextGateway {
    suspend fun resolve(identity: ReviewSettingsIdentity?): ReviewSettingsContext?
}
