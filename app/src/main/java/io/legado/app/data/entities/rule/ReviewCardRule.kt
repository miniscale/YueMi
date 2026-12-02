package io.legado.app.data.entities.rule

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

/** Source-owned selectors. payloadRule returns complete native-card v1 JSON, never truncated text. */
@Parcelize
data class ReviewCardTypeRuleEntity(
    var provider: String = "body",
    var listRule: String = "",
    var payloadRule: String = "",
    var paragraphIndexRule: String = "",
    var siteParagraphIdRule: String = "",
) : Parcelable

@Parcelize
data class ReviewCardRule(
    var chapterUrl: String = "",
    var godReview: ReviewCardTypeRuleEntity = ReviewCardTypeRuleEntity(),
    var authorReview: ReviewCardTypeRuleEntity = ReviewCardTypeRuleEntity(),
    var authorSay: ReviewCardTypeRuleEntity = ReviewCardTypeRuleEntity(),
    var chapterSay: ReviewCardTypeRuleEntity = ReviewCardTypeRuleEntity(),
) : Parcelable
