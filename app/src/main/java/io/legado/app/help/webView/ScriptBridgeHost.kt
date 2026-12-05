package io.legado.app.help.webView

import io.legado.app.data.entities.BookSource

/** 脚本桥的页面操作边界，后台调用不必依赖任何 UI 实现。 */
interface ScriptBridgeHost {
    fun searchBook(key: String, searchScope: String?)
    fun searchBook(key: String, source: BookSource)
    fun addBook(bookUrl: String)
    fun showPhoto(src: String)
    fun open(name: String, url: String?, title: String?, origin: String?)
    fun showBrowser(url: String, html: String?, preloadJs: String?, config: String?)
}
