package io.legado.app.data.repository

import io.legado.app.data.entities.rule.ReviewCardRule
import io.legado.app.data.entities.rule.ReviewCardTypeRuleEntity
import io.legado.app.domain.model.ReviewCardRules
import io.legado.app.domain.model.ReviewCardTypeRule

/**
 * 统一阅读器与草稿测试的卡片规则实体／领域模型转换，避免两条链路对缺省值有不同解释。
 * 仅处理已知的四种卡片类型，不执行规则，也不负责保存书源。
 */
object CardReviewRuleMapper {
    /** 将可空书源规则转为领域规则；缺省字段与 JSON 显式 null 均归一为正文模式或空规则。 */
    fun fromEntity(rule: ReviewCardRule?): ReviewCardRules = if (rule == null) ReviewCardRules() else
        ReviewCardRules(rule.chapterUrl.orEmpty(), mapOf(
            "godReview" to rule.godReview.domain(), "authorReview" to rule.authorReview.domain(),
            "authorSay" to rule.authorSay.domain(), "chapterSay" to rule.chapterSay.domain(),
        ))

    /** 转回书源实体；缺少的已知类型使用默认规则，未知类型不写入实体。 */
    fun toEntity(rules: ReviewCardRules): ReviewCardRule {
        fun type(kind: String): ReviewCardTypeRuleEntity {
            val rule = rules.types[kind] ?: ReviewCardTypeRule()
            return ReviewCardTypeRuleEntity(rule.provider, rule.listRule, rule.payloadRule,
                rule.paragraphIndexRule, rule.siteParagraphIdRule)
        }
        return ReviewCardRule(rules.chapterUrl, type("godReview"), type("authorReview"),
            type("authorSay"), type("chapterSay"))
    }

    // Gson 可能绕过 Kotlin 非空声明写入 JSON 的显式 null，必须逐类型、逐字段兜底。
    private fun ReviewCardTypeRuleEntity?.domain() = ReviewCardTypeRule(
        provider = this?.provider ?: "body",
        listRule = this?.listRule.orEmpty(),
        payloadRule = this?.payloadRule.orEmpty(),
        paragraphIndexRule = this?.paragraphIndexRule.orEmpty(),
        siteParagraphIdRule = this?.siteParagraphIdRule.orEmpty(),
    )
}
