package io.legado.app.data.repository

import io.legado.app.domain.gateway.ReviewCardDraftGateway
import io.legado.app.domain.gateway.ReviewCardTestChapter
import io.legado.app.domain.model.ReviewCardDiagnostic
import io.legado.app.domain.model.ReviewCardPlacement
import io.legado.app.domain.model.ReviewCardRequest
import io.legado.app.domain.model.ReviewCardResponse
import io.legado.app.domain.model.ReviewCardResult
import io.legado.app.domain.model.ReviewCardRules
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * 编排用户显式发起的草稿测试：复用捕获的正文响应，或为目标章节获取一次正文响应。
 * 随后复用阅读器卡片网关，最多再发出一次供各卡片类型共享的附加请求。
 * 不遍历正文下一页，也不持久化书源；失败诊断只包含固定阶段码。
 */
class ReviewCardDraftLoader(
    private val fetch: suspend (String) -> ReviewCardResponse,
    private val parseBody: (ReviewCardResponse, ReviewCardTestChapter) -> Body,
    private val loadCards: suspend (ReviewCardRequest) -> ReviewCardResult,
) : ReviewCardDraftGateway {
    /** 经过正文处理后得到的普通段落总数与正文内已有卡片，用于段落索引校验及失败回退。 */
    data class Body(val paragraphCount: Int, val cards: List<ReviewCardPlacement>)

    /**
     * 校验目标并执行一次测试；捕获响应模式不请求章节正文，仍允许卡片规则自身的附加请求。
     * 普通异常转为对应阶段的失败结果，协程取消继续向上传播；不信任传入的段落数，重新解析统计。
     */
    override suspend fun test(identity: String, rules: ReviewCardRules, chapter: ReviewCardTestChapter): ReviewCardResult {
        fun failure(reason: String) = ReviewCardResult(identity, emptyList(),
            listOf(ReviewCardDiagnostic("chapter", "failed", 0, reason)))
        if (chapter.bookUrl.isBlank() || chapter.chapterUrl.isBlank() || chapter.chapterIndex < 0) {
            return failure("invalid_context")
        }
        var stage = "chapter_request_failed"
        return try {
            val response = if (chapter.useCapturedResponse) {
                require(chapter.body.toByteArray(Charsets.UTF_8).size <= RuleReviewCardRepository.MAX_RESPONSE_BYTES)
                ReviewCardResponse(chapter.body, chapter.chapterUrl)
            } else fetch(chapter.chapterUrl)
            currentCoroutineContext().ensureActive()
            stage = "chapter_content_failed"
            val body = parseBody(response, chapter)
            require(body.paragraphCount >= 0)
            currentCoroutineContext().ensureActive()
            stage = "card_parse_failed"
            val result = loadCards(ReviewCardRequest(identity, response.body, response.baseUrl,
                body.paragraphCount, rules, body.cards))
            currentCoroutineContext().ensureActive()
            result.copy(diagnostics = listOf(ReviewCardDiagnostic("chapter",
                if (chapter.useCapturedResponse) "captured" else "loaded", body.paragraphCount)) + result.diagnostics)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // 网络或 JS 异常可能带出完整脚本与鉴权头，只返回固定阶段码，避免泄露原始异常。
            failure(stage)
        }
    }
}
