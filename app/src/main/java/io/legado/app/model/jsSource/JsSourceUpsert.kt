package io.legado.app.model.jsSource

import io.legado.app.R
import io.legado.app.data.AppDatabase
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookSource
import io.legado.app.help.source.SourceHelp
import io.legado.app.help.source.SourceRecycleBinHelp
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.currentCoroutineContext
import splitties.init.appCtx
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * 串行校验并保存单文件 JS 书源。
 *
 * 保存前会重新跑一遍脚本提取 `config`（脚本里的默认值可能变了），
 * 再与库里同 URL 的旧书源比对：只更新脚本管理的字段，保留用户的启用状态/分组/排序/评分。
 * 加互斥锁是因为提取阶段就要 eval 脚本，并发保存同一 URL 会互相覆盖或撞改名。
 */
object JsSourceUpsert {

    const val MAX_SOURCE_BYTES = 1024 * 1024

    enum class PayloadIssue {
        EMPTY,
        TOO_LARGE,
    }

    private val saveMutex = Mutex()

    fun validatePayload(text: String?): PayloadIssue? {
        if (text.isNullOrBlank()) return PayloadIssue.EMPTY
        if (text.length > MAX_SOURCE_BYTES ||
            text.toByteArray(Charsets.UTF_8).size > MAX_SOURCE_BYTES
        ) {
            return PayloadIssue.TOO_LARGE
        }
        return null
    }

    suspend fun save(
        text: String,
        openedSourceUrl: String? = null,
        timeoutMillis: Long? = null,
    ): BookSource {
        validatePayload(text)?.let {
            throw IllegalArgumentException(
                appCtx.getString(
                    if (it == PayloadIssue.EMPTY) R.string.js_source_error_empty
                    else R.string.js_source_error_too_large
                ),
            )
        }
        return withSaveLock(timeoutMillis) {
            withContext(IO) {
                val oldUrl = openedSourceUrl?.takeIf(String::isNotBlank)
                val openedSource = oldUrl?.let(appDb.bookSourceDao::getBookSource)
                if (oldUrl != null && openedSource == null) {
                    throw IllegalArgumentException(
                        appCtx.getString(R.string.js_source_error_not_found)
                    )
                }
                val source = if (timeoutMillis == null) {
                    JsSourceConfig.extract(text, currentCoroutineContext(), openedSource?.jsLib)
                } else {
                    withTimeout(timeoutMillis) {
                        JsSourceConfig.extract(text, currentCoroutineContext(), openedSource?.jsLib)
                    }
                }
                val result = commitExtracted(source, oldUrl) { snapshots ->
                    SourceRecycleBinHelp.recycleBookSources(snapshots)
                }
                if (result.changed) SourceHelp.afterBookSourceSaved(result.previous, result.source)
                result.source
            }
        }
    }

    internal suspend fun <T> withSaveLock(
        timeoutMillis: Long? = null,
        block: suspend () -> T,
    ): T {
        if (timeoutMillis == null) {
            saveMutex.lock()
        } else {
            withTimeout(timeoutMillis) { saveMutex.lock() }
        }
        return try {
            block()
        } finally {
            saveMutex.unlock()
        }
    }

    internal fun prepareForSave(
        source: BookSource,
        old: BookSource?,
        stamp: Long = System.currentTimeMillis(),
    ): Boolean {
        preserveUserState(source, old)
        val changed = old == null || !equalIgnoringManagedUpdateTime(source, old)
        if (changed) {
            source.lastUpdateTime = stamp
            source.mainJs?.let { script ->
                JsSourceConfig.stampLastUpdateTime(script, stamp)?.let { source.mainJs = it }
            }
        } else {
            source.lastUpdateTime = old.lastUpdateTime
            source.mainJs = old.mainJs
        }
        return changed
    }

    internal fun equalIgnoringManagedUpdateTime(source: BookSource, old: BookSource): Boolean {
        val normalizedSource = source.copy(mainJs = normalizeManagedUpdateTime(source.mainJs))
        val normalizedOld = old.copy(mainJs = normalizeManagedUpdateTime(old.mainJs))
        return normalizedSource.equal(normalizedOld) &&
            normalizedSource.exploreScreen.orEmpty() == normalizedOld.exploreScreen.orEmpty() &&
            normalizedSource.eventListener == normalizedOld.eventListener &&
            normalizedSource.customButton == normalizedOld.customButton
    }

    private fun normalizeManagedUpdateTime(script: String?): String? = script?.let { JsSourceConfig.stampLastUpdateTime(it, 0) ?: it }

    internal fun hasTargetConflict(
        openedSource: BookSource?,
        targetSource: BookSource?,
        targetUrl: String,
    ): Boolean = openedSource != null &&
        openedSource.bookSourceUrl != targetUrl &&
        targetSource != null

    internal data class CommitResult(
        val source: BookSource,
        val previous: BookSource?,
        val changed: Boolean,
    )

    /** 提取可能耗时；提交时必须在事务内重读，避免旧快照复活已删源或覆盖新状态。 */
    internal fun commitExtracted(
        source: BookSource,
        openedSourceUrl: String?,
        database: AppDatabase = appDb,
        recycle: (List<BookSource>) -> Unit = { SourceRecycleBinHelp.recycleBookSources(it) },
    ): CommitResult {
        val openedUrl = openedSourceUrl?.takeIf(String::isNotBlank)
        var result: CommitResult? = null
        database.runInTransaction {
            val dao = database.bookSourceDao
            val latestOpened = openedUrl?.let(dao::getBookSource)
            if (openedUrl != null && latestOpened == null) {
                throw IllegalArgumentException(appCtx.getString(R.string.js_source_error_not_found))
            }
            val target = dao.getBookSource(source.bookSourceUrl)
            if (hasTargetConflict(latestOpened, target, source.bookSourceUrl)) {
                throw IllegalArgumentException(appCtx.getString(R.string.js_source_error_url_conflict))
            }
            val latest = latestOpened ?: target
            val changed = prepareForSave(source, latest)
            if (!changed && latest != null) {
                result = CommitResult(latest, latest, false)
            } else {
                SourceHelp.saveEditedBookSource(latest?.bookSourceUrl, source, database) { snapshots ->
                    recycle(snapshots)
                }
                result = CommitResult(source, latest, true)
            }
        }
        return checkNotNull(result)
    }

    internal fun preserveUserState(source: BookSource, old: BookSource?) {
        old ?: return
        source.enabled = old.enabled
        source.enabledExplore = old.enabledExplore
        source.customOrder = old.customOrder
        source.weight = old.weight
        source.respondTime = old.respondTime
        if (source.bookSourceGroup.isNullOrBlank()) {
            source.bookSourceGroup = old.bookSourceGroup
        }
    }
}
