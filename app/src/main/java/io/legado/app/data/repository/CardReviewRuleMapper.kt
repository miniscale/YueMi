package io.legado.app.data.repository

import io.legado.app.data.entities.rule.ReviewCardRule
import io.legado.app.data.entities.rule.ReviewCardTypeRuleEntity
import io.legado.app.domain.model.ReviewCardRules
import io.legado.app.domain.model.ReviewCardTypeRule

/** Entity/domain boundary for both reader integration and draft tests. */
object CardReviewRuleMapper {
    fun fromEntity(rule: ReviewCardRule?): ReviewCardRules = if (rule == null) ReviewCardRules() else
        ReviewCardRules(rule.chapterUrl.orEmpty(), mapOf(
            "godReview" to rule.godReview.domain(), "authorReview" to rule.authorReview.domain(),
            "authorSay" to rule.authorSay.domain(), "chapterSay" to rule.chapterSay.domain(),
        ))

    fun toEntity(rules: ReviewCardRules): ReviewCardRule {
        fun type(kind: String): ReviewCardTypeRuleEntity {
            val rule = rules.types[kind] ?: ReviewCardTypeRule()
            return ReviewCardTypeRuleEntity(rule.provider, rule.listRule, rule.payloadRule,
                rule.paragraphIndexRule, rule.siteParagraphIdRule)
        }
        return ReviewCardRule(rules.chapterUrl, type("godReview"), type("authorReview"),
            type("authorSay"), type("chapterSay"))
    }

    // Gson can assign explicit JSON null despite Kotlin's entity declarations. Normalize per kind.
    private fun ReviewCardTypeRuleEntity?.domain() = ReviewCardTypeRule(
        provider = this?.provider ?: "body",
        listRule = this?.listRule.orEmpty(),
        payloadRule = this?.payloadRule.orEmpty(),
        paragraphIndexRule = this?.paragraphIndexRule.orEmpty(),
        siteParagraphIdRule = this?.siteParagraphIdRule.orEmpty(),
    )
}
