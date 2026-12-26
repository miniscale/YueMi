package io.legado.app.model.localBook

import kotlinx.coroutines.CancellationException

/** 按输入文件而非解压后的书籍统计结果，供界面只更新成功项。 */
internal data class LocalFileBatchResult<T>(
    val succeeded: Set<T>,
    val failures: List<Pair<T, Exception>>
)

/** 单个文件返回 false 或抛出异常都不应阻止后续文件；协程取消除外。 */
internal fun <T> processLocalFiles(
    files: Collection<T>,
    operation: (T) -> Boolean
): LocalFileBatchResult<T> {
    val succeeded = linkedSetOf<T>()
    val failures = mutableListOf<Pair<T, Exception>>()
    for (file in files) {
        try {
            check(operation(file)) { "文件操作返回失败" }
            succeeded.add(file)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failures.add(file to e)
        }
    }
    return LocalFileBatchResult(succeeded, failures)
}
