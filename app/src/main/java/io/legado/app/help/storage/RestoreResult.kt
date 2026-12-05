package io.legado.app.help.storage

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** 恢复按提交边界报告结果；失败保留原因，重试仅替换失败的边界。 */
data class RestoreResult(
    val items: List<RestoreItemResult>,
    val session: RestoreSession? = null,
) {
    val retryKeys: List<String> get() = items.filter {
        it.status == RestoreItemStatus.Failure || it.status == RestoreItemStatus.Conflict
    }.map { it.key }
    val status: RestoreStatus get() = when {
        items.none { it.status == RestoreItemStatus.Success } -> RestoreStatus.Failed
        retryKeys.isNotEmpty() -> RestoreStatus.Partial
        else -> RestoreStatus.Complete
    }

    companion object {
        /** action 的成功返回必须代表该边界已提交；取消不转换为普通失败。 */
        suspend fun run(
            keys: List<String>,
            previous: RestoreResult? = null,
            action: suspend (String) -> Unit,
        ): RestoreResult {
            val results = previous?.items?.associateByTo(linkedMapOf()) { it.key } ?: linkedMapOf()
            for (key in keys) {
                currentCoroutineContext().ensureActive()
                if (previous != null && key !in previous.retryKeys) continue
                results[key] = try {
                    action(key)
                    RestoreItemResult(key, RestoreItemStatus.Success)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    RestoreItemResult(key, when (error) {
                        is RestoreConflictException -> RestoreItemStatus.Conflict
                        is RestoreSkippedException -> RestoreItemStatus.Skipped
                        else -> RestoreItemStatus.Failure
                    }, error)
                }
            }
            return RestoreResult(results.values.toList(), previous?.session)
        }
    }
}

/** 重试固定原选择和策略，并用源目录内容摘要拒绝已被其他备份操作替换的暂存包。 */
data class RestoreSession(
    val sourcePath: String,
    val sourceDigest: String,
    val selected: Set<String>?,
    val policy: RestorePolicy,
    val snapshotRequired: Boolean = false,
    val snapshotPath: String? = null,
)

enum class RestoreStatus { Complete, Partial, Failed }
enum class RestoreItemStatus { Success, Skipped, Failure, Conflict }
data class RestoreItemResult(val key: String, val status: RestoreItemStatus, val error: Throwable? = null)
class RestoreConflictException(message: String) : Exception(message)
class RestoreSkippedException(message: String) : Exception(message)
