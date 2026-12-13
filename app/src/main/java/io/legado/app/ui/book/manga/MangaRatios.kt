package io.legado.app.ui.book.manga

/** 阅读页持有的有界页面比例缓存；跨书共用 URL 时按书籍隔离，随页面释放。 */
internal class MangaRatios {
    private val ratios = LinkedHashMap<Pair<String, String>, Float>(128, 0.75f, true)

    @Synchronized
    fun get(bookUrl: String, url: String): Float? = ratios[bookUrl to url]

    @Synchronized
    fun bookRatio(bookUrl: String): Float {
        val values = ratios.filterKeys { it.first == bookUrl }.values
        return if (values.isEmpty()) 1.45f else values.average().toFloat().coerceIn(0.3f, 6f)
    }

    @Synchronized
    fun put(bookUrl: String, url: String, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val ratio = height.toFloat() / width
        if (ratio !in 0.1f..20f) return
        ratios[bookUrl to url] = ratio
        if (ratios.size > 256) ratios.remove(ratios.keys.first())
    }

    @Synchronized
    fun clear() = ratios.clear()
}
