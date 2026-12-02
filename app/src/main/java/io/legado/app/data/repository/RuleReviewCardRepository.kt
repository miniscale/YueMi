package io.legado.app.data.repository

import io.legado.app.domain.gateway.RuleReviewCardGateway
import io.legado.app.domain.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.InputStream

/** Chapter-scoped selection with an injected bounded transport and selector parser.
 * No pagination or per-paragraph request exists here. Errors expose stable codes, never script text.
 */
class RuleReviewCardRepository(
    private val fetch: suspend (String) -> ReviewCardResponse = { error("No transport") },
    private val parse: (String, ReviewCardTypeRule, String, String) -> List<ReviewCardPlacement>,
    private val requestTimeoutMillis: Long? = null,
) : RuleReviewCardGateway {
    init {
        require(requestTimeoutMillis == null || requestTimeoutMillis > 0)
    }
    override suspend fun load(request: ReviewCardRequest): ReviewCardResult {
        require(request.paragraphCount >= 0)
        val cards = mutableListOf<ReviewCardPlacement>()
        val diagnostics = mutableListOf<ReviewCardDiagnostic>()
        val active = ReviewCardRules.kinds.intersect(request.visibleKinds)
        var fetched: ReviewCardResponse? = null
        var requestFailed = false
        var requestTimedOut = false
        fun configured(kind: String, rule: ReviewCardTypeRule) =
            rule.listRule.isNotBlank() && rule.payloadRule.isNotBlank() &&
                (kind !in ReviewCardRules.paragraphKinds || rule.paragraphIndexRule.isNotBlank())
        if (request.rules.chapterUrl.isNotBlank() && active.any { kind ->
                val rule = request.rules.types[kind] ?: ReviewCardTypeRule()
                rule.provider == "rule" && configured(kind, rule)
            }) {
            try {
                // Consume only this optional request's deadline; parent timeouts still cancel layout.
                fetched = if (requestTimeoutMillis == null) fetch(request.rules.chapterUrl)
                else withTimeoutOrNull(requestTimeoutMillis) { fetch(request.rules.chapterUrl) }
                requestTimedOut = fetched == null
                requestFailed = requestTimedOut
            } catch (e: CancellationException) { throw e
            } catch (_: Exception) { requestFailed = true }
        }
        var chapterChars = 0
        for (kind in active) {
            currentCoroutineContext().ensureActive()
            val rule = request.rules.types[kind] ?: ReviewCardTypeRule()
            val existing = request.existing.filter { it.kind == kind }
            if (rule.provider == "body") {
                cards += existing
                diagnostics += ReviewCardDiagnostic(kind, "body", existing.size)
                continue
            }
            try {
                require(rule.provider == "rule") { "invalid_provider" }
                require(configured(kind, rule)) { "missing_fields" }
                check(!requestFailed)
                require(fetched != null || request.responseAvailable) { "response_unavailable" }
                val data = fetched ?: ReviewCardResponse(request.body, request.baseUrl)
                require(data.body.length <= MAX_RESPONSE_BYTES) { "response_limit" }
                val parsed = parse(kind, rule, data.body, data.baseUrl)
                require(parsed.size <= 100) { "card_limit" }
                require(parsed.all { it.kind == kind &&
                    (if (kind in ReviewCardRules.paragraphKinds)
                        it.paragraphIndex != null && it.paragraphIndex in 1..request.paragraphCount
                    else it.paragraphIndex == null) }) { "invalid_index" }
                val size = parsed.sumOf { it.source.length.toLong() }
                require(size + chapterChars <= 524_288) { "chapter_limit" }
                chapterChars += size.toInt()
                cards += parsed
                diagnostics += ReviewCardDiagnostic(kind, if (parsed.isEmpty()) "empty" else "success", parsed.size)
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                cards += existing
                val reason = when {
                    requestTimedOut -> "request_timeout"
                    requestFailed -> "request_failed"
                    rule.provider !in setOf("body", "rule") -> "invalid_provider"
                    rule.listRule.isBlank() || rule.payloadRule.isBlank() -> "missing_fields"
                    e.message in REASONS -> e.message.orEmpty()
                    else -> "parse_failed"
                }
                diagnostics += ReviewCardDiagnostic(kind, if (existing.isEmpty()) "failed" else "fallback", existing.size, reason)
            }
        }
        return ReviewCardResult(request.identity, cards.toList(), diagnostics.toList())
    }

    companion object {
        const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
        private val REASONS = setOf("invalid_provider", "missing_fields", "card_limit", "payload_limit",
            "invalid_payload", "wrong_kind", "missing_index_rule", "invalid_index", "site_id_limit",
            "chapter_limit", "response_limit", "response_unavailable")

        /** Reads at most limit + 1 decompressed bytes, rejecting before any large String is formed. */
        fun readBounded(stream: InputStream): ByteArray {
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val read = stream.read(buffer, 0, minOf(buffer.size, MAX_RESPONSE_BYTES + 1 - output.size()))
                if (read < 0) break
                require(output.size() + read <= MAX_RESPONSE_BYTES) { "Card response exceeds limit" }
                output.write(buffer, 0, read)
            }
            return output.toByteArray()
        }
    }
}
