package io.legado.app.domain.gateway

import io.legado.app.domain.model.ReviewCardResult
import io.legado.app.domain.model.ReviewCardRules

/** 显式指定的不可变测试目标。捕获响应模式下绝不从网络获取正文。 */
data class ReviewCardTestChapter(
    val bookUrl: String = "",
    val bookName: String = "",
    val chapterUrl: String = "",
    val chapterName: String = "",
    val chapterIndex: Int = 0,
    val body: String = "",
    val paragraphCount: Int = 0,
    val useCapturedResponse: Boolean = false,
    val chapterCount: Int = 0,
)

/** 绑定到一个不可变的书源草稿；不暴露保存操作。 */
fun interface ReviewCardDraftGateway {
    suspend fun test(identity: String, rules: ReviewCardRules, chapter: ReviewCardTestChapter): ReviewCardResult
    /** 在发布或重新显示前再次校验已完成的结果，不发起 HTTP 请求。 */
    suspend fun isCurrent(result: ReviewCardResult): Boolean = result.contextFingerprint.isEmpty()
}
