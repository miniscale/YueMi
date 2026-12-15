package io.legado.app.ui.book.cache

import io.legado.app.web.mcp.chapterWindowEnd
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class CacheScanTest {
    @Test fun slowBookDoesNotBlockPublication() = runTest {
        val slow = CompletableDeferred<Unit>()
        var active = 0
        var peak = 0
        val seen = mutableListOf<Int>()
        val job = launch {
            scanCaches((1..100).toList()) {
                peak = maxOf(peak, ++active)
                if (it == 1) slow.await() else delay(1)
                active--
                it
            }.collect { seen.add(it) }
        }
        testScheduler.advanceUntilIdle()
        assertEquals(99, seen.size)
        assertTrue(peak in 2..4)
        slow.complete(Unit)
        job.join()
        assertEquals(1, seen.last())
    }

    @Test fun emptyMediaStillNeedsChapters() {
        assertFalse(needsChapters(false, emptySet()))
        assertTrue(needsChapters(true, emptySet()))
        assertTrue(needsChapters(false, setOf("chapter.txt")))
    }

    @Test fun positionsFollowCommittedList() {
        assertEquals(1, cachePositions(listOf("a", "b"))["b"])
        val filtered = cachePositions(listOf("b"))
        assertEquals(0, filtered["b"])
        assertNull(filtered["a"])
    }

    @Test fun exclusiveEndIsBoundedWithoutOverflow() {
        assertEquals(200, chapterWindowEnd(100, 100, 1000, null))
        assertEquals(123, chapterWindowEnd(100, 100, 1000, 123))
        assertEquals(1000, chapterWindowEnd(100, Int.MAX_VALUE, 1000, null))
        assertEquals(1000, chapterWindowEnd(Int.MAX_VALUE, 100, 1000, null))
        assertEquals(100, chapterWindowEnd(100, 100, 1000, 50))
    }
}
