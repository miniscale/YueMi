package io.legado.app.domain.model

/** 书源规则独立于阅读器样式和段评启用开关。 */
data class ReviewCardTypeRule(
    val provider: String = "body",
    val listRule: String = "",
    val payloadRule: String = "",
    val paragraphIndexRule: String = "",
    val siteParagraphIdRule: String = "",
)

data class ReviewCardRules(
    val chapterUrl: String = "",
    val types: Map<String, ReviewCardTypeRule> = emptyMap(),
) {
    companion object {
        val kinds = setOf("godReview", "authorReview", "authorSay", "chapterSay")
        val paragraphKinds = setOf("godReview", "authorReview")
    }
}

/** paragraphIndex 为 null 表示章末位置，不表示尚未解析的段落锚点。 */
data class ReviewCardPlacement(
    val kind: String,
    val source: String,
    val paragraphIndex: Int?,
    val siteParagraphId: String = "",
)

/** 调用方捕获的请求快照；identity 由调用方提供，用于关联请求与结果。 */
data class ReviewCardRequest(
    val identity: String,
    val body: String,
    val baseUrl: String,
    val paragraphCount: Int,
    val rules: ReviewCardRules,
    val existing: List<ReviewCardPlacement> = emptyList(),
    val visibleKinds: Set<String> = ReviewCardRules.kinds,
    /** 为 false 表示未捕获章节原始响应；提取后的阅读正文不能替代原始响应。 */
    val responseAvailable: Boolean = true,
)

data class ReviewCardResponse(val body: String, val baseUrl: String)
/** 只使用稳定的原因码；原始传输或脚本错误可能泄露带鉴权信息的请求数据。 */
data class ReviewCardDiagnostic(val kind: String, val status: String, val count: Int, val reason: String = "")
data class ReviewCardResult(
    val identity: String,
    val cards: List<ReviewCardPlacement>,
    val diagnostics: List<ReviewCardDiagnostic>,
    /** 不透明的书源及鉴权摘要；不含请求头、Cookie 或账号原文。 */
    val contextFingerprint: String = "",
)
