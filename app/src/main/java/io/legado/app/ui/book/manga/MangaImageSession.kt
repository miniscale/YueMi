package io.legado.app.ui.book.manga

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookSource

/**
 * 一批页面共用的图片请求快照，避免后台下载读取切书或编辑书源后的可变全局对象。
 * 只在书籍或图片请求配置变化时重建；书籍配置和图片解密规则单独复制。
 */
internal class MangaImageSession(book: Book?, source: BookSource?) {
    private val ownerBook = book
    private val ownerSource = source

    val book = book?.copy(readConfig = book.readConfig?.copy())
    val source = source?.copy(ruleContent = source.ruleContent?.copy())
    val ratioKey = listOf(book?.bookUrl.orEmpty(), book?.origin.orEmpty())
        .joinToString("") { "${it.length}:$it" }

    fun matches(book: Book?, source: BookSource?): Boolean =
        ownerBook === book && ownerSource === source &&
            this.book?.bookUrl == book?.bookUrl && this.book?.origin == book?.origin &&
            this.book?.name == book?.name && this.source?.bookSourceUrl == source?.bookSourceUrl &&
            this.source?.header == source?.header && this.source?.jsLib == source?.jsLib &&
            this.source?.loginUrl == source?.loginUrl &&
            this.source?.enabledCookieJar == source?.enabledCookieJar &&
            this.source?.concurrentRate == source?.concurrentRate &&
            this.source?.ruleContent?.imageDecode == source?.ruleContent?.imageDecode

    companion object {
        fun cacheKey(bookUrl: String, sourceOrigin: String, path: String): List<String> =
            listOf(bookUrl, sourceOrigin, path)
    }
}
