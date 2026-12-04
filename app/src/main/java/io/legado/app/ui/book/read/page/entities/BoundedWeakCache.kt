package io.legado.app.ui.book.read.page.entities

import java.lang.ref.WeakReference
import java.util.LinkedHashMap

/** 以弱引用保存大位图，并按访问顺序限制强引用键的数量；各操作同步，值仍可能随时被回收。 */
internal class BoundedWeakCache<K, V : Any>(private val maxEntries: Int) {

    private val entries = object : LinkedHashMap<K, WeakReference<V>>(maxEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, WeakReference<V>>?): Boolean =
            size > maxEntries
    }

    init {
        require(maxEntries > 0)
    }
    /** 返回仍存活的值；值已回收时同时移除对应的键。 */
    @Synchronized
    fun get(key: K): V? {
        val value = entries[key]?.get()
        if (value == null) entries.remove(key)
        return value
    }
    /** 写入前清理已回收的值；超过容量时淘汰最久未访问的条目。 */
    @Synchronized
    fun put(key: K, value: V) {
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            if (iterator.next().value.get() == null) iterator.remove()
        }
        entries[key] = WeakReference(value)
    }

    @Synchronized
    fun remove(key: K) {
        entries.remove(key)
    }
    /** 在缓存锁内按键筛选并删除条目，供整组位图失效时使用。 */
    @Synchronized
    fun removeKeys(predicate: (K) -> Boolean) {
        val iterator = entries.keys.iterator()
        while (iterator.hasNext()) {
            if (predicate(iterator.next())) iterator.remove()
        }
    }

    @Synchronized
    fun clear() {
        entries.clear()
    }
}
