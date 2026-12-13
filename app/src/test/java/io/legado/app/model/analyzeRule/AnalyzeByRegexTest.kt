package io.legado.app.model.analyzeRule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AnalyzeByRegexTest {
    @Test
    fun `unmatched optional groups keep their indices as empty strings`() {
        assertEquals(listOf("book", "book", ""), AnalyzeByRegex.getElement("book", arrayOf("(book)(author)?")))
    }

    @Test
    fun `alternative captures agree between single and list extraction`() {
        val rules = arrayOf("(book)|(author)")
        assertEquals(listOf("author", "", "author"), AnalyzeByRegex.getElement("author", rules))
        assertEquals(AnalyzeByRegex.getElements("author", rules).first(), AnalyzeByRegex.getElement("author", rules))
    }

    @Test
    fun `matched empty groups and chained rules preserve their values`() {
        assertEquals(listOf("book", "book", ""), AnalyzeByRegex.getElement("prefix-book", arrayOf("book", "(book)()")))
        assertEquals(listOf("bookauthor", "book", "author"), AnalyzeByRegex.getElement("bookauthor", arrayOf("(book)(author)?")))
        assertNull(AnalyzeByRegex.getElement("other", arrayOf("(book)(author)?")))
    }
}
