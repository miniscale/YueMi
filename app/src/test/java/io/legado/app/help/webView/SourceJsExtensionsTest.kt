package io.legado.app.help.webView

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceJsExtensionsTest {
    @Test
    fun absentHostKeepsNavigationAsNoOpAndEmptySourceValues() {
        val bridge = SourceJsExtensions(null, null)
        bridge.searchBook("query")
        bridge.searchBook("query", "scope")
        bridge.addBook("book")
        bridge.showPhoto("photo")
        bridge.open("login")
        bridge.open("rss", "url", "title", "origin")
        assertEquals("", bridge.get("key"))
        assertEquals("value", bridge.put("key", "value"))
    }

    @Test
    fun navigationForwardsArgumentsToExplicitHost() {
        val calls = mutableListOf<String>()
        val host = object : ScriptBridgeHost {
            override fun searchBook(key: String, searchScope: String?) { calls += "search:$key:$searchScope" }
            override fun searchBook(key: String, source: io.legado.app.data.entities.BookSource) = Unit
            override fun addBook(bookUrl: String) { calls += "add:$bookUrl" }
            override fun showPhoto(src: String) { calls += "photo:$src" }
            override fun open(name: String, url: String?, title: String?, origin: String?) {
                calls += "open:$name:$url:$title:$origin"
            }
            override fun showBrowser(url: String, html: String?, preloadJs: String?, config: String?) = Unit
        }
        val bridge = SourceJsExtensions(null, null, host = host)
        bridge.searchBook("query", "scope")
        bridge.addBook("book")
        bridge.showPhoto("photo")
        bridge.open("rss", "url", "title", "origin")
        assertEquals(listOf("search:query:scope", "add:book", "photo:photo", "open:rss:url:title:origin"), calls)
    }

    @Test
    fun compatibilityOverloadsRemainAvailable() {
        val arities = SourceJsExtensions::class.java.methods.groupBy { it.name }
        assertTrue(arities.getValue("open").map { it.parameterCount }.containsAll(listOf(1, 2, 3, 4)))
        assertTrue(arities.getValue("searchBook").map { it.parameterCount }.containsAll(listOf(1, 2)))
        assertTrue(arities.getValue("getString").map { it.parameterCount }.containsAll(listOf(1, 2, 3)))
        assertEquals(SourceJsExtensions::class.java, WebJsExtensions::class.java.superclass)
    }
}
