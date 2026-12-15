package io.legado.app.api.controller

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 按同步文件身份串行处理上传和回写，保留主动回翻。固定分片避免长期持有书名。 */
internal object ProgressOrder {
    private val locks = Array(64) { Mutex() }

    suspend fun <T> save(name: String, author: String, block: suspend () -> T): T =
        locks[(name to author).hashCode() and locks.lastIndex].withLock { block() }
}
