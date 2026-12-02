package io.legado.app.data.repository

import io.legado.app.domain.model.ReviewCardPlacement
import io.legado.app.domain.model.ReviewCardRules
import io.legado.app.domain.model.ReviewCardTypeRule
import io.legado.app.model.NativeReviewCard
import okio.ByteString.Companion.encodeUtf8

/** Pure selector adapter. Complete payloads pass through the existing strict native-card protocol. */
internal class RuleReviewCardParser(
    private val elements: (String) -> List<Any>,
    private val string: (Any, String) -> String,
) {
    fun parse(kind: String, rule: ReviewCardTypeRule): List<ReviewCardPlacement> {
        val rows = elements(rule.listRule)
        require(rows.size <= 100) { "card_limit" }
        return rows.map { row ->
            val payload = string(row, rule.payloadRule)
            require(payload.length <= 98_304) { "payload_limit" }
            val bytes = payload.encodeUtf8()
            require(bytes.size <= 98_304) { "payload_limit" }
            val source = "native://review,{\"nativeCard\":\"${bytes.base64()}\"}"
            val card = requireNotNull(NativeReviewCard.parse(source)) { "invalid_payload" }
            require(card.kind == kind) { "wrong_kind" }
            val index = if (kind in ReviewCardRules.paragraphKinds) {
                require(rule.paragraphIndexRule.isNotBlank()) { "missing_index_rule" }
                val value = string(row, rule.paragraphIndexRule).trim()
                try { value.toBigDecimalOrNull()?.intValueExact() }
                catch (_: ArithmeticException) { null }
                    ?: throw IllegalArgumentException("invalid_index")
            } else null
            val siteId = if (rule.siteParagraphIdRule.isBlank()) "" else
                string(row, rule.siteParagraphIdRule)
            require(siteId.length <= 128) { "site_id_limit" }
            ReviewCardPlacement(kind, source, index, siteId)
        }
    }
}
