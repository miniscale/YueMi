package io.legado.app.model

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 单次章节排版串行使用的头像等待预算；只累计加载头像的耗时，不把正文排版时间计入。
 * 预算耗尽后仍允许调用方读取已有头像缓存，但不再为冷缓存挂起正文排版。
 */
internal class NativeReviewAvatarBudget(
    private val clockMillis: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private var remainingMillis = 1_200L

    /** 在剩余预算内等待，保留父任务取消；底层必须提供可协作取消的加载操作。 */
    suspend fun <T> await(block: suspend () -> T): T? {
        currentCoroutineContext().ensureActive()
        if (remainingMillis <= 0) return null
        val start = clockMillis()
        return try {
            withTimeoutOrNull(remainingMillis) { block() }
        } finally {
            remainingMillis = (remainingMillis - (clockMillis() - start).coerceAtLeast(0)).coerceAtLeast(0)
        }
    }
}
