package io.legado.app.domain.gateway

import io.legado.app.domain.model.ParagraphReviewItem
import io.legado.app.domain.model.ParagraphReviewPage
import io.legado.app.domain.model.ReviewFilter

/** 原生页只消费结构化评论；脚本执行与数据库访问留在数据层。 */
interface ParagraphReviewGateway {
    /** Only bridge sources have an original script page to fall back to. */
    val supportsLegacyFallback: Boolean get() = true

    suspend fun loadPage(page: Int, filter: ReviewFilter): ParagraphReviewPage
    suspend fun loadReplies(root: ParagraphReviewItem, page: Int): ParagraphReviewPage
}
