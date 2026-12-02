package io.legado.app.data.repository

import io.legado.app.domain.model.ParagraphReviewItem
import io.legado.app.domain.model.ParagraphReviewPage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ParagraphReviewPageCacheTest {
    private fun page(id: String) = ParagraphReviewPage(emptyList(), 0, false, id)

    @Test fun `successful result expires from completion time and hits do not extend ttl`() = runTest {
        var now = 0L
        val cache = ParagraphReviewPageCache(ttlMillis = 30, clock = { now })
        var loads = 0
        suspend fun load() = cache.getOrLoad("key") { loads++; now = 10; page("result") }
        load()
        now = 39
        load()
        assertEquals(1, loads)
        now = 40
        load()
        assertEquals(2, loads)
    }

    @Test fun `least recently used entry is evicted at bounded capacity`() = runTest {
        val cache = ParagraphReviewPageCache(maxEntries = 2)
        cache.getOrLoad("a") { page("a") }
        cache.getOrLoad("b") { page("b") }
        cache.getOrLoad("a") { error("should hit") }
        cache.getOrLoad("c") { page("c") }
        assertEquals("new-b", cache.getOrLoad("b") { page("new-b") }.pageKey)
    }

    @Test fun `same key merges concurrent callers`() = runTest {
        val cache = ParagraphReviewPageCache()
        val release = CompletableDeferred<Unit>()
        var loads = 0
        val first = async(start = CoroutineStart.UNDISPATCHED) {
            cache.getOrLoad("key") { loads++; release.await(); page("first") }
        }
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            cache.getOrLoad("key") { loads++; page("second") }
        }
        release.complete(Unit)
        assertEquals(first.await(), second.await())
        assertEquals(1, loads)
    }

    @Test fun `cancelled waiter does not cancel producer or cache`() = runTest {
        val cache = ParagraphReviewPageCache()
        val release = CompletableDeferred<Unit>()
        val first = async(start = CoroutineStart.UNDISPATCHED) {
            cache.getOrLoad("key") { release.await(); page("first") }
        }
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            cache.getOrLoad("key") { error("should join") }
        }
        second.cancelAndJoin()
        release.complete(Unit)
        assertEquals("first", first.await().pageKey)
        assertEquals("first", cache.getOrLoad("key") { error("should hit") }.pageKey)
    }

    @Test fun `cancelled producer lets existing waiter retry without poisoning cache`() = runTest {
        val cache = ParagraphReviewPageCache()
        val first = async(start = CoroutineStart.UNDISPATCHED) {
            cache.getOrLoad("key") { awaitCancellation() }
        }
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            cache.getOrLoad("key") { page("replacement") }
        }
        first.cancelAndJoin()
        assertEquals("replacement", second.await().pageKey)
        assertEquals("replacement", cache.getOrLoad("key") { error("should hit") }.pageKey)
    }

    @Test fun `failure is shared but never cached`() = runTest {
        val cache = ParagraphReviewPageCache()
        val release = CompletableDeferred<Unit>()
        val first = async(start = CoroutineStart.UNDISPATCHED) {
            runCatching { cache.getOrLoad("key") { release.await(); error("failed") } }
        }
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            runCatching { cache.getOrLoad("key") { error("must join") } }
        }
        release.complete(Unit)
        assertEquals("failed", first.await().exceptionOrNull()?.message)
        assertEquals("failed", second.await().exceptionOrNull()?.message)
        assertEquals("retry", cache.getOrLoad("key") { page("retry") }.pageKey)
    }

    @Test fun `aggregate retained weight evicts old entries before count limit`() = runTest {
        val cache = ParagraphReviewPageCache(maxEntries = 32, maxWeight = 600)
        val first = page("a".repeat(200))
        val second = page("b".repeat(200))
        cache.getOrLoad("a") { first }
        cache.getOrLoad("b") { second }
        assertEquals(second, cache.getOrLoad("b") { error("should hit") })
        assertEquals("reloaded", cache.getOrLoad("a") { page("reloaded") }.pageKey)
    }

    @Test fun `oversized result is returned but not cached or allowed to evict a usable entry`() = runTest {
        val cache = ParagraphReviewPageCache(maxWeight = 200)
        cache.getOrLoad("small") { page("small") }
        val oversized = page("x".repeat(1_000))
        var loads = 0
        repeat(2) { assertEquals(oversized, cache.getOrLoad("large") { loads++; oversized }) }
        assertEquals(2, loads)
        assertEquals("small", cache.getOrLoad("small") { error("should remain cached") }.pageKey)
    }

    @Test fun `nested replies count toward bounded object budget`() = runTest {
        val cache = ParagraphReviewPageCache()
        val oversized = ParagraphReviewPage(List(6) { root ->
            ParagraphReviewItem("root$root", replies = List(200) { ParagraphReviewItem("reply$it") })
        }, 0, false, "nested")
        var loads = 0
        repeat(2) { cache.getOrLoad("nested") { loads++; oversized } }
        assertEquals(2, loads)
    }

    @Test fun `overflow flights bypass merging without retaining more keys`() = runTest {
        val cache = ParagraphReviewPageCache(maxEntries = 1)
        val first = async(start = CoroutineStart.UNDISPATCHED) {
            cache.getOrLoad("busy") { awaitCancellation() }
        }
        assertEquals("other", cache.getOrLoad("other") { page("other") }.pageKey)
        first.cancelAndJoin()
    }
}
