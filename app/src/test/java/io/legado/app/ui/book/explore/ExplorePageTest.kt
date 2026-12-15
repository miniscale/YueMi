package io.legado.app.ui.book.explore

import org.junit.Assert.assertEquals
import org.junit.Test

class ExplorePageTest {
    @Test fun overlappingPages() {
        val books = linkedSetOf("B", "C")
        val added = newPreviousItems(books, listOf("A", "A", "B"))
        assertEquals(1, added.size)
        assertEquals(listOf("A", "B", "C", "D"), added + books + "D")
    }

    @Test fun preloadedListSurvivesRuleChanges() {
        val raw = listOf("A", "B", "B")
        val (all, visible) = explorePage(raw) { it.filterNot { name -> name == "B" } }
        assertEquals(listOf("A"), visible.toList())
        assertEquals(listOf("A", "B"), all.toList())
    }
}
