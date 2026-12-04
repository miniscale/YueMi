package io.legado.app.data.entities.rule

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

/**
 * 书源定义的单类原生评论卡片提取规则。
 * [payloadRule] 应提取完整的原生卡片 v1 JSON；解析器校验完整载荷，不截断为展示文本。
 */
@Parcelize
data class ReviewCardTypeRuleEntity(
    var provider: String = "body",
    var listRule: String = "",
    var payloadRule: String = "",
    var paragraphIndexRule: String = "",
    var siteParagraphIdRule: String = "",
) : Parcelable

/** 章节级卡片入口及四种原生评论卡片的提取规则。 */
@Parcelize
data class ReviewCardRule(
    var chapterUrl: String = "",
    var godReview: ReviewCardTypeRuleEntity = ReviewCardTypeRuleEntity(),
    var authorReview: ReviewCardTypeRuleEntity = ReviewCardTypeRuleEntity(),
    var authorSay: ReviewCardTypeRuleEntity = ReviewCardTypeRuleEntity(),
    var chapterSay: ReviewCardTypeRuleEntity = ReviewCardTypeRuleEntity(),
) : Parcelable
