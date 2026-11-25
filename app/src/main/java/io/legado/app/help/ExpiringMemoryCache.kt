package io.legado.app.help

import androidx.collection.LruCache

/**
 * 同时保存原始截止时间的内存 LRU，避免磁盘缓存回填后变成永久有效。
 *
 * 仅在访问时移除过期项，不引入定时清理或后台唤醒。读取、过期移除与覆盖写
 * 使用同一把锁，防止一次过期读取误删刚写入的新值。
 */
internal class ExpiringMemoryCache(
    maxSize: Int,
    private val sizeOf: (Any) -> Int,
    private val currentTimeMillis: () -> Long = System::currentTimeMillis,
) {
    private class Entry(val value: Any, val deadline: Long, val size: Int)

    private val cache = object : LruCache<String, Entry>(maxSize) {
        override fun sizeOf(key: String, value: Entry): Int = value.size
    }

    /** [deadline] 是绝对毫秒时间戳，0 表示永久有效；过期写入仅使同键旧值失效。 */
    @Synchronized
    fun put(key: String, value: Any, deadline: Long = 0L) {
        if (deadline != 0L && deadline <= currentTimeMillis()) {
            cache.remove(key)
            return
        }
        cache.put(key, Entry(value, deadline, sizeOf(value)))
    }

    @Synchronized
    operator fun get(key: String): Any? {
        val entry = cache[key] ?: return null
        if (entry.deadline != 0L && entry.deadline <= currentTimeMillis()) {
            cache.remove(key)
            return null
        }
        return entry.value
    }

    @Synchronized
    fun remove(key: String) {
        cache.remove(key)
    }

    @Synchronized
    fun keys(): Set<String> = cache.snapshot().keys
}
