package io.legado.app.help.glide

import org.junit.Assert.*
import org.junit.Test

class HtmlCoverCacheTest {
    @Test fun fiftyCoversRespectByteBudgetAndRecentHits() {
        val cache = HtmlCoverCache<String, Int>(24 * 1024 * 1024) { it }
        repeat(50) { cache.putIfCurrent("book$it", 600 * 900 * 4, cache.generation()) }
        assertTrue(cache.sizeBytes() <= 24 * 1024 * 1024)
        assertNull(cache["book0"])
        val bytes = cache.sizeBytes()
        repeat(100) { assertEquals(600 * 900 * 4, cache["book49"]) }
        assertEquals(bytes, cache.sizeBytes())
    }
    @Test fun invalidationRejectsOldRendering() {
        val cache = HtmlCoverCache<String, Int>(100) { it }
        val old = cache.generation()
        cache.putIfCurrent("template", 40, old)
        cache.clear()
        assertFalse(cache.putIfCurrent("template", 40, old))
        assertNull(cache["template"])
        assertTrue(cache.putIfCurrent("template", 50, cache.generation()))
    }
    @Test fun pressureTrimsAndPreventsOldRefill() {
        val cache = HtmlCoverCache<String, Int>(100) { it }
        val old = cache.generation()
        repeat(5) { cache.putIfCurrent("book$it", 20, old) }
        cache.trimToHalf()
        assertTrue(cache.sizeBytes() <= 50)
        assertFalse(cache.putIfCurrent("late", 20, old))
        cache.clear()
        assertEquals(0, cache.sizeBytes())
    }
    @Test fun oversizedValueDoesNotEvictUsefulEntries() {
        val cache = HtmlCoverCache<String, Int>(100) { it }
        cache.putIfCurrent("small", 50, cache.generation())
        assertFalse(cache.putIfCurrent("large", 101, cache.generation()))
        assertEquals(50, cache["small"])
    }
    @Test fun budgetScalesWithHeapAndCapsAt24MiB() {
        assertEquals(8 * 1024 * 1024, htmlCoverCacheBudget(256L * 1024 * 1024))
        assertEquals(24 * 1024 * 1024, htmlCoverCacheBudget(2048L * 1024 * 1024))
    }
}
