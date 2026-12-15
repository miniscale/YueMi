package io.legado.app.ui.book.explore

/** 遇到重叠页保留既有行的位置，仅给新行分配顶部滚动偏移。 */
internal fun <T> newPreviousItems(current: Set<T>, page: List<T>) =
    page.distinct().filterNot { it in current }

internal fun <T> explorePage(raw: List<T>, filter: (List<T>) -> List<T>) =
    raw.toCollection(linkedSetOf()) to filter(raw).toCollection(linkedSetOf())
