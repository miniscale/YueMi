package io.legado.app.data.repository

import io.legado.app.data.entities.Book
import io.legado.app.domain.model.ReadRecordBookKey
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

/**
 * 阅读记录的页级元数据缓存。数据库实体在章节和封面间共享，空结果也缓存。
 * 失效通过替换整代缓存实现；旧任务只持有旧代，不会污染刷新后的结果。
 * 所有封面入口共享四个许可，同书并发请求串行复用同一结果。
 */
internal class ReadRecordMetadataLoader(
    private val readBooks: suspend (List<ReadRecordBookKey>) -> Map<ReadRecordBookKey, Book>,
    private val resolveCover: suspend (Book?) -> String?,
) {
    private class Generation {
        val booksLock = Mutex()
        val books = mutableMapOf<ReadRecordBookKey, Book?>()
        val coverLocks = mutableMapOf<ReadRecordBookKey, Mutex>()
        val covers = mutableMapOf<ReadRecordBookKey, String?>()
    }

    @Volatile private var generation = Generation()
    private val coverPermits = Semaphore(4)

    fun invalidate() {
        generation = Generation()
    }

    suspend fun prepare(keys: List<ReadRecordBookKey>) {
        prepare(generation, keys)
    }

    private suspend fun prepare(current: Generation, keys: List<ReadRecordBookKey>) {
        current.booksLock.withLock {
            val missing = keys.distinct().filterNot { current.books.containsKey(it) }
            if (missing.isEmpty()) return@withLock
            val found = readBooks(missing)
            missing.forEach { current.books[it] = found[it] }
        }
    }

    suspend fun getChapterTitle(key: ReadRecordBookKey): String? {
        val current = generation
        prepare(current, listOf(key))
        return current.booksLock.withLock { current.books[key]?.durChapterTitle }
    }

    suspend fun getCover(key: ReadRecordBookKey): String? {
        val current = generation
        prepare(current, listOf(key))
        val lock = current.booksLock.withLock { current.coverLocks.getOrPut(key) { Mutex() } }
        return lock.withLock {
            val cached = current.booksLock.withLock {
                current.covers.containsKey(key) to current.covers[key]
            }
            if (cached.first) return@withLock cached.second
            val book = current.booksLock.withLock { current.books[key] }
            val cover = coverPermits.withPermit { resolveCover(book) }
            current.booksLock.withLock { current.covers[key] = cover }
            cover
        }
    }
}
