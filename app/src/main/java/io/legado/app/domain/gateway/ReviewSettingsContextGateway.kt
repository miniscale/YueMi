package io.legado.app.domain.gateway

import io.legado.app.domain.model.ReviewSettingsContext
import io.legado.app.domain.model.ReviewSettingsIdentity

/** Resolves only locally stored identities and capabilities; never runs a source rule. */
fun interface ReviewSettingsContextGateway {
    suspend fun resolve(identity: ReviewSettingsIdentity?): ReviewSettingsContext?
}
