package io.legado.app.domain.model

import io.legado.app.domain.gateway.ReviewCardTestChapter

/** 轻量编辑器状态；书源代码与凭据绝不进入 Fragment 参数或保存状态。 */
data class ReviewCardSavedDraft(
    val rules: ReviewCardRules = ReviewCardRules(),
    val chapter: ReviewCardTestChapter = ReviewCardTestChapter(),
    val selectedKind: String = "godReview",
    val scrollY: Int = 0,
    val focusedField: String = "",
    val selectionStart: Int = 0,
    val selectionEnd: Int = 0,
    val sourceChanged: Boolean = false,
) {
    companion object {
        /** 测试样本由私有恢复数据提供；旧的阅读 Intent 仅作为初始默认值。 */
        fun recover(initial: ReviewCardSavedDraft, saved: ReviewCardSavedDraft?,
            newContext: ReviewCardTestChapter? = null): ReviewCardSavedDraft {
            val recovered = saved ?: initial
            return if (newContext == null) recovered else recovered.copy(chapter = newContext)
        }
    }
}
