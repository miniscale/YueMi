package io.legado.app.help

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExpiringMemoryCacheTest {

    private var now = 1_000L
    private val cache = ExpiringMemoryCache(
        maxSize = 8,
        sizeOf = { it.toString().length },
        currentTimeMillis = { now },
    )

    @Test
    fun expiresAtTheOriginalDeadline() {
        cache.put("token", "value", deadline = 2_000L)
        now = 1_999L
        assertEquals("value", cache["token"])

        now = 2_000L
        assertNull(cache["token"])
        assertEquals(emptySet<String>(), cache.keys())
    }

    @Test
    fun diskRefillDoesNotExtendTheDeadline() {
        now = 1_800L
        cache.put("refill", "value", deadline = 2_000L)
        now = 2_001L

        assertNull(cache["refill"])
    }

    @Test
    fun explicitMemoryValuesKeepTheirTypesAndHaveNoDeadline() {
        cache.put("value", 42)
        now = Long.MAX_VALUE

        assertEquals(42, cache["value"])
    }

    @Test
    fun replacementDoesNotKeepThePreviousDeadline() {
        cache.put("token", "old", deadline = 2_000L)
        cache.put("token", "new")
        now = 3_000L

        assertEquals("new", cache["token"])
    }

    @Test
    fun keepsTheExistingValueSizeBudgetAndLruOrder() {
        cache.put("first", "aaaa")
        cache.put("second", "bbbb")
        assertEquals("aaaa", cache["first"])
        cache.put("third", "cccc")

        assertNull(cache["second"])
        assertEquals("aaaa", cache["first"])
        assertEquals("cccc", cache["third"])
    }

    @Test
    fun expiredEntriesReleaseTheirSizeBudget() {
        cache.put("old", "12345678", deadline = 2_000L)
        now = 2_000L
        assertNull(cache["old"])
        cache.put("first", "aaaa")
        cache.put("second", "bbbb")

        assertEquals(setOf("first", "second"), cache.keys())
    }

    @Test
    fun alreadyExpiredWritesDoNotEvictLiveEntries() {
        cache.put("live", "12345678")
        cache.put("expired", "12345678", deadline = now)

        assertEquals("12345678", cache["live"])
        assertNull(cache["expired"])
    }

    @Test
    fun removeClearsValueAndDeadline() {
        cache.put("key", "old", deadline = 2_000L)
        cache.remove("key")
        assertNull(cache["key"])
        cache.put("key", "new")
        now = 3_000L

        assertEquals("new", cache["key"])
    }
}
