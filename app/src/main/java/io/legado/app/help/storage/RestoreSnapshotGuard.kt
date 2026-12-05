package io.legado.app.help.storage

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File

/** 恢复会话的保护门；成功后只复验原快照，避免用部分恢复的数据替换回滚点。 */
internal object RestoreSnapshotGuard {
    const val KEY = "preRestoreSnapshot"

    data class Preparation(val session: RestoreSession, val failure: RestoreItemResult? = null)

    /** 必须在任何恢复副作用前调用；取消不变成可重试的普通失败。 */
    suspend fun prepare(
        session: RestoreSession,
        create: suspend () -> File?,
        validate: suspend (File) -> Boolean,
    ): Preparation {
        if (!session.snapshotRequired) return Preparation(session)
        return try {
            currentCoroutineContext().ensureActive()
            val snapshot = session.snapshotPath?.let(::File) ?: create()
            check(snapshot != null && validate(snapshot)) { "恢复前快照生成或校验失败，已停止恢复" }
            currentCoroutineContext().ensureActive()
            Preparation(session.copy(snapshotPath = snapshot.absolutePath))
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Preparation(session, RestoreItemResult(KEY, RestoreItemStatus.Failure, error))
        }
    }
}
