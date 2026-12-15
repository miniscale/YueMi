package io.legado.app.model.webBook

import io.legado.app.data.entities.SearchBook
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** 每次新搜索独享一份索引。每类按上一次发布的次序稳定排序，来源数追平时不跳行。 */
internal class SearchIndex(private val key: String) {
    private class Bucket {
        val byName = hashMapOf<Pair<String, String>, SearchBook>()
        val rows = arrayListOf<SearchBook>()
    }

    private val exact = Bucket()
    private val tags = Bucket()
    private val contains = Bucket()
    private val other = Bucket()

    suspend fun merge(incoming: List<SearchBook>, precision: Boolean): List<SearchBook> {
        val context = currentCoroutineContext()
        val changed = mutableSetOf<Bucket>()
        if (precision) {
            other.byName.clear()
            other.rows.clear()
        }
        for (book in incoming) {
            context.ensureActive()
            val bucket = when {
                book.name == key || book.author == key -> exact
                book.kind?.contains(key) == true -> tags
                book.name.contains(key) || book.author.contains(key) -> contains
                precision -> continue
                else -> other
            }
            val row = bucket.byName.getOrPut(book.name to book.author) {
                bucket.rows.add(book)
                book
            }
            if (row !== book && row.origins.add(book.origin)) changed.add(bucket)
        }
        changed.remove(other)
        changed.forEach { it.rows.sortByDescending { row -> row.origins.size } }
        return buildList {
            addAll(exact.rows)
            addAll(tags.rows)
            addAll(contains.rows)
            addAll(other.rows)
        }
    }
}

/** 同一页内合并多源并发状态，完成时由调用方另发终态。 */
internal class SearchProgressGate {
    private var last: Long? = null

    @Synchronized
    fun shouldPublish(now: Long): Boolean {
        last?.let { if (now - it < 150) return false }
        last = now
        return true
    }
}
