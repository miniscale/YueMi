package io.legado.app.ui.book.manga

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MangaRatiosTest {
    @Test fun sameUrlInDifferentBooksDoesNotShareRatio() {
        val ratios = MangaRatios()
        ratios.put("book-a", "image", 100, 200)
        ratios.put("book-b", "image", 100, 500)
        assertEquals(2f, ratios.get("book-a", "image")!!, 0f)
        assertEquals(5f, ratios.get("book-b", "image")!!, 0f)
        assertNull(ratios.get("book-c", "image"))
        ratios.put("book-a", "image", 100, 300)
        assertEquals(3f, ratios.bookRatio("book-a"), 0f)
    }

    @Test fun longReadEvictsOldEntriesAndIgnoresInvalidDimensions() {
        val ratios = MangaRatios()
        repeat(300) { ratios.put("book", it.toString(), 100, 200) }
        assertNull(ratios.get("book", "0"))
        ratios.put("book", "299", 0, 100)
        assertEquals(2f, ratios.get("book", "299")!!, 0f)
        ratios.clear()
        assertEquals(1.45f, ratios.bookRatio("book"), 0f)
    }
}
