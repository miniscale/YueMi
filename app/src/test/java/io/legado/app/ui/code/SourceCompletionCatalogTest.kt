package io.legado.app.ui.code

import org.junit.Assert.*
import org.junit.Test

class SourceCompletionCatalogTest {
    @Test
    fun completesMemberWithoutReplacingReceiver() {
        val match = SourceCompletionCatalog.complete("java.aj").single()
        assertEquals("ajax", match.name)
        assertEquals(2, match.replaceLength)
        assertTrue(match.description.contains("url"))
        assertTrue(SourceCompletionCatalog.complete("other.aj").isEmpty())
    }

    @Test
    fun supportsPropertiesAndRejectsNestedOrQuotedReceivers() {
        assertTrue(SourceCompletionCatalog.complete("source.getV").any { it.name == "getVariable" })
        assertTrue(SourceCompletionCatalog.complete("book.na").any { it.name == "name" })
        assertTrue(SourceCompletionCatalog.complete("other.java.aj").isEmpty())
        assertTrue(SourceCompletionCatalog.complete("'java.aj").isEmpty())
    }
}
