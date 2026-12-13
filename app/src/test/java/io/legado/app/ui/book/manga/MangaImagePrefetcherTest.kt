package io.legado.app.ui.book.manga

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MangaImagePrefetcherTest {
    @Test fun scrollingKeepsInflightRequestsAndUsesConfiguredConcurrency() = runTest {
        val started = mutableListOf<String>()
        val release = CompletableDeferred<Unit>()
        val prefetcher = MangaImagePrefetcher(backgroundScope, StandardTestDispatcher(testScheduler)) {
            started += it
            release.await()
        }
        prefetcher.prefetch(listOf("a", "b", "c"))
        runCurrent()
        repeat(30) { prefetcher.prefetch(listOf("a", "b", "c")) }
        runCurrent()
        assertEquals(listOf("a", "b"), started)
        release.complete(Unit)
        runCurrent()
        assertEquals(listOf("a", "b", "c"), started)
        prefetcher.prefetch(listOf("d"))
        runCurrent()
        assertEquals("d", started.last())
        prefetcher.clear()
    }

    @Test fun clearingDropsOldQueueAndNewRequestsStillRun() = runTest {
        val finished = mutableListOf<String>()
        val release = CompletableDeferred<Unit>()
        val prefetcher = MangaImagePrefetcher(backgroundScope, StandardTestDispatcher(testScheduler)) {
            if (it != "new") release.await()
            finished += it
        }
        prefetcher.prefetch(listOf("a", "b", "c"))
        runCurrent()
        prefetcher.clear()
        prefetcher.prefetch(listOf("new"))
        runCurrent()
        release.complete(Unit)
        runCurrent()
        assertEquals(listOf("new"), finished)
        prefetcher.clear()
    }

    @Test fun longScrollKeepsQueueBounded() = runTest {
        val started = mutableListOf<String>()
        val prefetcher = MangaImagePrefetcher(backgroundScope, StandardTestDispatcher(testScheduler)) {
            started += it
        }
        prefetcher.prefetch((0..9999).map(Int::toString))
        runCurrent()
        assertTrue(started.size in 1..24)
        prefetcher.clear()
    }

    @Test fun completedRequestsAreNotReadAgainOnEveryScroll() = runTest {
        val started = mutableListOf<String>()
        val prefetcher = MangaImagePrefetcher(backgroundScope, StandardTestDispatcher(testScheduler)) {
            started += it
        }
        repeat(30) {
            prefetcher.prefetch(listOf("a", "b", "c"))
            runCurrent()
        }
        assertEquals(listOf("a", "b", "c"), started)
        prefetcher.clear()
    }

    @Test fun failedRequestsCanBeRetriedAndClearDropsCompletedEntries() = runTest {
        var attempts = 0
        val prefetcher = MangaImagePrefetcher(backgroundScope, StandardTestDispatcher(testScheduler)) {
            if (++attempts == 1) error("retryable download failure")
        }
        prefetcher.prefetch(listOf("a"))
        runCurrent()
        prefetcher.prefetch(listOf("a"))
        runCurrent()
        assertEquals(2, attempts)
        prefetcher.clear()
        prefetcher.prefetch(listOf("a"))
        runCurrent()
        assertEquals(3, attempts)
        prefetcher.clear()
    }

    @Test fun duplicateCandidatesDoNotScanAnEntireChapter() = runTest {
        var candidatesRead = 0
        val candidates = object : AbstractList<String>() {
            override val size = 10_000
            override fun get(index: Int): String {
                candidatesRead++
                return "duplicate"
            }
        }
        val prefetcher = MangaImagePrefetcher(backgroundScope, StandardTestDispatcher(testScheduler)) {}
        prefetcher.prefetch(candidates)
        assertTrue(candidatesRead <= 24)
        prefetcher.clear()
    }

    @Test fun recentlyCompletedEntriesStayBoundedAndPreferRecentlyUsedUrls() = runTest {
        val started = mutableListOf<String>()
        val prefetcher = MangaImagePrefetcher(backgroundScope, StandardTestDispatcher(testScheduler)) {
            started += it
        }
        repeat(256) {
            prefetcher.prefetch(listOf(it.toString()))
            runCurrent()
        }
        prefetcher.prefetch(listOf("0"))
        prefetcher.prefetch(listOf("256"))
        runCurrent()
        prefetcher.prefetch(listOf("0", "1"))
        runCurrent()
        assertEquals(1, started.count { it == "0" })
        assertEquals(2, started.count { it == "1" })
        prefetcher.clear()
    }
}
