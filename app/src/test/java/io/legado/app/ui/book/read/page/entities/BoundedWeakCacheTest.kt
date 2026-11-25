package io.legado.app.ui.book.read.page.entities

import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class BoundedWeakCacheTest {

    @Test
    fun `alternating oversized keys reuse still live values`() {
        val cache = BoundedWeakCache<String, Any>(2)
        val first = Any()
        val second = Any()

        cache.put("first", first)
        cache.put("second", second)

        assertSame(first, cache.get("first"))
        assertSame(second, cache.get("second"))
    }

    @Test
    fun `key metadata stays bounded with access ordered eviction`() {
        val cache = BoundedWeakCache<String, Any>(2)
        val first = Any()
        val second = Any()
        val third = Any()
        cache.put("first", first)
        cache.put("second", second)
        cache.get("first")
        cache.put("third", third)

        assertSame(first, cache.get("first"))
        assertNull(cache.get("second"))
        assertSame(third, cache.get("third"))
    }

    @Test
    fun `remove keys clears associated scaled cache entries`() {
        val cache = BoundedWeakCache<String, Any>(2)
        val value = Any()
        val other = Any()
        cache.put("image_10_20", value)
        cache.put("other_10_20", other)

        cache.removeKeys { it.startsWith("image_") }

        assertNull(cache.get("image_10_20"))
        assertSame(other, cache.get("other_10_20"))
    }
}
