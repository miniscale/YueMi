package io.legado.app.ui.rss.read

import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 切文和刷新立即作废上一代，提交串行化，主线程不等待数据库写入。 */
internal class RssGeneration {
    private val generation = AtomicLong()
    private val writes = Mutex()

    private var cancelPrevious: (() -> Unit)? = null

    @Synchronized
    fun begin(): Long {
        val token = generation.incrementAndGet()
        val cancel = cancelPrevious
        cancelPrevious = null
        cancel?.invoke()
        return token
    }

    /** 初次读取可能在切文后才完成准备，迟到的任务不能替换新任务。 */
    @Synchronized
    fun track(token: Long, cancel: () -> Unit) {
        if (current(token)) cancelPrevious = cancel else cancel()
    }

    fun current(token: Long) = generation.get() == token

    suspend fun commit(token: Long, block: () -> Unit) = writes.withLock {
        if (current(token)) block()
    }
}
