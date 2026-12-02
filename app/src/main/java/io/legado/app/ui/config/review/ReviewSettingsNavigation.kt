package io.legado.app.ui.config.review

import android.content.Intent
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.repository.ReviewSettingsContextRepository
import io.legado.app.domain.model.ReviewSettingsIdentity
import kotlinx.coroutines.CancellationException

/** Only explicit identities can enable source actions. Name extras are display hints, not identity. */
internal fun Intent.reviewSettingsIdentity(): ReviewSettingsIdentity? {
    val source = getStringExtra("sourceUrl")?.takeIf { it.isNotBlank() } ?: return null
    val book = getStringExtra("bookUrl")?.takeIf { it.isNotBlank() } ?: return null
    val chapter = getStringExtra("chapterUrl")?.takeIf { it.isNotBlank() } ?: return null
    if (!hasExtra("chapterIndex")) return null
    return ReviewSettingsIdentity(source, book, chapter, getIntExtra("chapterIndex", -1))
}

/** Local IO only; a DB error disables source actions and leaves global settings usable. */
internal suspend fun resolveReviewSettingsContext(identity: ReviewSettingsIdentity?) = try {
    ReviewSettingsContextRepository(appDb.bookDao, appDb.bookChapterDao, appDb.bookSourceDao).resolve(identity)
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (error: Exception) {
    AppLog.put("AppTag.ReviewSettings: resolve explicit context failed", error)
    null
}
