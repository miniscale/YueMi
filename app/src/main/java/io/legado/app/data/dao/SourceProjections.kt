package io.legado.app.data.dao

data class CheckSourceItem(val bookSourceUrl: String, val bookSourceName: String)

/** 一次加书操作复用同一组规则，损坏的表达式只跳过当前候选。 */
class UrlCandidate(val bookSourceUrl: String, val bookUrlPattern: String) {
    private val regex by lazy { runCatching { bookUrlPattern.toRegex() }.getOrNull() }

    fun matches(url: String) = regex?.matches(url) == true
}
