package io.legado.app.ui.config.review

import android.content.Intent
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.repository.ReviewSettingsContextRepository
import io.legado.app.domain.model.ReviewSettingsIdentity
import kotlinx.coroutines.CancellationException

/**
 * 从显式传入的书源、书籍和章节标识构造上下文身份，不以名称推断身份。
 *
 * 此处仅检查 URL 非空及 chapterIndex 是否传入，身份有效性由后续仓库查询校验。
 */
internal fun Intent.reviewSettingsIdentity(): ReviewSettingsIdentity? {
    val source = getStringExtra("sourceUrl")?.takeIf { it.isNotBlank() } ?: return null
    val book = getStringExtra("bookUrl")?.takeIf { it.isNotBlank() } ?: return null
    val chapter = getStringExtra("chapterUrl")?.takeIf { it.isNotBlank() } ?: return null
    if (!hasExtra("chapterIndex")) return null
    return ReviewSettingsIdentity(source, book, chapter, getIntExtra("chapterIndex", -1))
}

/**
 * 仅通过本地仓库校验上下文，不发起书源请求。
 *
 * 无有效身份或查询异常时返回 null，使书源操作不可用而保留全局设置入口；协程取消继续抛出。
 */
internal suspend fun resolveReviewSettingsContext(identity: ReviewSettingsIdentity?) = try {
    ReviewSettingsContextRepository(appDb.bookDao, appDb.bookChapterDao, appDb.bookSourceDao).resolve(identity)
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (error: Exception) {
    AppLog.put("AppTag.ReviewSettings: resolve explicit context failed", error)
    null
}
