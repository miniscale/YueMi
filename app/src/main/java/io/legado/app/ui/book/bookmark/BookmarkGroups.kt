package io.legado.app.ui.book.bookmark

import io.legado.app.data.entities.Bookmark

/** 缓存有序书签的书籍分组；搜索时保留隐藏分组的折叠选择。仅在主线程使用。 */
internal class BookmarkGroups {
    private class Group(val items: List<Bookmark>) {
        val key = items.first().let { it.bookName to it.bookAuthor }
        val title = "${key.first}(${key.second})"
    }

    private var groups = emptyList<Group>()
    private val collapsed = HashSet<Pair<String, String>>()
    private var headerPositions = IntArray(0)
    private var visibleCount = 0

    // 适配器会复制列表，不在此长期持有第二份可见项数组。
    val visibleItems: List<Bookmark>
        get() = buildList(visibleCount) {
            for (group in groups) {
                if (group.key in collapsed) add(group.items.first()) else addAll(group.items)
            }
        }

    fun setItems(items: List<Bookmark>) {
        val result = ArrayList<Group>()
        var start = 0
        for (index in 1..items.size) {
            if (index == items.size || items[index].bookName != items[start].bookName ||
                items[index].bookAuthor != items[start].bookAuthor
            ) {
                result.add(Group(items.subList(start, index)))
                start = index
            }
        }
        groups = result
        rebuildHeaderPositions()
    }

    fun isHeader(position: Int) = position in 0 until visibleCount &&
        headerPositions.binarySearch(position) >= 0

    fun headerText(position: Int) = groupAt(position)?.title.orEmpty()

    fun isCollapsed(position: Int) = groupAt(position)?.key in collapsed

    fun toggleGroup(position: Int): Boolean {
        val key = groupAt(position)?.key ?: return false
        if (!collapsed.add(key)) collapsed.remove(key)
        rebuildHeaderPositions()
        return true
    }

    fun isAllCollapsed() = groups.isNotEmpty() && groups.all { it.key in collapsed }

    fun collapseAll(): Boolean {
        var changed = false
        for (group in groups) {
            if (collapsed.add(group.key)) changed = true
        }
        if (changed) rebuildHeaderPositions()
        return changed
    }

    fun expandAll(): Boolean {
        var changed = false
        for (group in groups) {
            if (collapsed.remove(group.key)) changed = true
        }
        if (changed) rebuildHeaderPositions()
        return changed
    }

    private fun groupAt(position: Int): Group? {
        if (position !in 0 until visibleCount) return null
        val index = headerPositions.binarySearch(position)
        return groups[if (index >= 0) index else -index - 2]
    }

    private fun rebuildHeaderPositions() {
        visibleCount = 0
        headerPositions = IntArray(groups.size) { index ->
            val position = visibleCount
            val group = groups[index]
            visibleCount += if (group.key in collapsed) 1 else group.items.size
            position
        }
    }
}
