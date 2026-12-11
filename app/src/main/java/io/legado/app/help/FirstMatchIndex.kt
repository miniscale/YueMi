package io.legado.app.help

/** 将有序快照建立为首项优先的索引，保持原先 find 的重复键语义。 */
fun <T, K> Iterable<T>.firstMatchIndex(key: (T) -> K): Map<K, T> {
    val result = LinkedHashMap<K, T>()
    for (item in this) {
        val itemKey = key(item)
        if (!result.containsKey(itemKey)) result[itemKey] = item
    }
    return result
}
