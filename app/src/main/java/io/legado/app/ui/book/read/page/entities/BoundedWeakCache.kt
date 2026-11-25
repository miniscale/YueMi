package io.legado.app.ui.book.read.page.entities

import java.lang.ref.WeakReference
import java.util.LinkedHashMap

/** Weakly retains values while bounding the strong key metadata used by oversized bitmap caches. */
internal class BoundedWeakCache<K, V : Any>(private val maxEntries: Int) {

    private val entries = object : LinkedHashMap<K, WeakReference<V>>(maxEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, WeakReference<V>>?): Boolean =
            size > maxEntries
    }

    init {
        require(maxEntries > 0)
    }

    @Synchronized
    fun get(key: K): V? {
        val value = entries[key]?.get()
        if (value == null) entries.remove(key)
        return value
    }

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
