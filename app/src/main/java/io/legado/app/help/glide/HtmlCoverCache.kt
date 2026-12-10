package io.legado.app.help.glide

import androidx.collection.LruCache

/** 缓存最多使用堆上限的 1/32，且不超过 24 MiB；渲染尺寸不随预算改变。 */
internal fun htmlCoverCacheBudget(heapBytes: Long): Int =
    (heapBytes / 32).coerceIn(1L, 24L * 1024 * 1024).toInt()

/** 按分配字节计量；代次阻止模板失效或内存回收后的旧渲染结果回填。 */
internal class HtmlCoverCache<K : Any, V : Any>(
    private val budgetBytes: Int,
    private val byteCount: (V) -> Int,
) {
    private var generation = 0L
    private val cache = object : LruCache<K, V>(budgetBytes) {
        override fun sizeOf(key: K, value: V): Int = byteCount(value)
    }

    @Synchronized
    fun generation(): Long = generation

    @Synchronized
    operator fun get(key: K): V? = cache[key]

    @Synchronized
    fun putIfCurrent(key: K, value: V, expectedGeneration: Long): Boolean {
        if (expectedGeneration != generation) return false
        val bytes = byteCount(value)
        if (bytes <= 0 || bytes > budgetBytes) return false
        cache.put(key, value)
        return true
    }

    @Synchronized
    fun clear() {
        generation++
        cache.evictAll()
    }

    @Synchronized
    fun trimToHalf() {
        generation++
        cache.trimToSize(budgetBytes / 2)
    }

    @Synchronized
    fun sizeBytes(): Int = cache.size()
}
