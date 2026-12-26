package io.legado.app.ui.code

/** 根据当前字段文本重新计算搜索结果位置，避免使用对话框打开时的陈旧偏移。 */
internal object RuleSearchMatchLocator {
    fun locateAll(text: String, query: String): List<Int> {
        if (query.isEmpty()) return emptyList()
        val matches = mutableListOf<Int>()
        var startIndex = 0
        while (true) {
            val index = text.indexOf(query, startIndex, ignoreCase = true)
            if (index < 0) return matches
            matches.add(index)
            startIndex = index + 1
        }
    }

    fun locate(text: String, query: String, occurrence: Int): Int? {
        if (query.isEmpty() || occurrence < 0) return null
        return locateAll(text, query).getOrNull(occurrence)
    }
}
