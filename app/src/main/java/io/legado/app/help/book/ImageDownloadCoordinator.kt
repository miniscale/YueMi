package io.legado.app.help.book

import kotlinx.coroutines.sync.Mutex

/** 按书籍图片目标协调下载；等待者也持有引用，取消或完成后才移除互斥锁。 */
internal class ImageDownloadCoordinator {
    private class Entry(val mutex: Mutex = Mutex(), var users: Int = 0)
    private val entries = HashMap<String, Entry>()

    internal val size: Int get() = synchronized(entries) { entries.size }

    /**
     * 按稳定的图片目标路径串行执行 [block]，返回其结果并原样传播异常。
     * 等待者在获取锁前已计入引用；等待或执行期间取消都会归还引用，最后一名使用者离开才回收锁。
     */
    suspend fun <T> withLock(key: String, block: suspend () -> T): T {
        val entry = synchronized(entries) {
            entries.getOrPut(key) { Entry() }.also { it.users++ }
        }
        var acquired = false
        try {
            entry.mutex.lock()
            acquired = true
            return block()
        } finally {
            if (acquired) entry.mutex.unlock()
            synchronized(entries) {
                if (--entry.users == 0) entries.remove(key)
            }
        }
    }
}
