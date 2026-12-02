package io.legado.app.model.webBook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReviewCardResponseProvenanceTest {
    @Test fun unknownOrCopiedBookCannotAcquireHistoricalResponse() {
        val cache = ReviewCardResponseProvenance()
        val owner = Any()
        assertNull(cache.responseBase(owner, "book", "accountA", "raw"))
        cache.remember(owner, "book", "accountA", "raw", "redirect")
        assertEquals("redirect", cache.responseBase(owner, "book", "accountA", "raw"))
        assertNull(cache.responseBase(Any(), "book", "accountA", "raw"))
    }

    @Test fun accountContextAndRawBodyMustStillMatch() {
        val cache = ReviewCardResponseProvenance()
        val owner = Any()
        cache.remember(owner, "bookA", "accountA", "rawA", "redirect")
        assertNull(cache.responseBase(owner, "bookA", "accountB", "rawA"))
        assertNull(cache.responseBase(owner, "bookB", "accountA", "rawA"))
        assertNull(cache.responseBase(owner, "bookA", "accountA", "rawB"))
        assertEquals("redirect", cache.responseBase(owner, "bookA", "accountA", "rawA"))
    }

    @Test fun boundedEntriesEvictOnlyOldestOwnerAndRejectOversizedRaw() {
        val cache = ReviewCardResponseProvenance(1)
        val first = Any()
        val second = Any()
        cache.remember(first, "book", "auth", "one", "first")
        cache.remember(second, "book", "auth", "two", "second")
        assertNull(cache.responseBase(first, "book", "auth", "one"))
        assertEquals("second", cache.responseBase(second, "book", "auth", "two"))
        cache.remember(second, "book", "auth", "x".repeat(2 * 1024 * 1024 + 1), "large")
        assertNull(cache.responseBase(second, "book", "auth", "two"))
    }
}
