package io.legado.app.help.book

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ImageDownloadCoordinatorTest {
    @Test fun concurrentReadersShareOneCompletedDownload() = runTest {
        val coordinator = ImageDownloadCoordinator()
        val release = CompletableDeferred<Unit>()
        var cached = false
        var downloads = 0
        val requests = List(8) {
            async {
                coordinator.withLock("book/image") {
                    if (!cached) {
                        downloads++
                        release.await()
                        cached = true
                    }
                }
            }
        }
        runCurrent()
        assertEquals(1, downloads)
        release.complete(Unit)
        requests.awaitAll()
        assertEquals(1, downloads)
        assertEquals(0, coordinator.size)
    }

    @Test fun cancellingOwnerAndWaiterDoesNotLoseQueuedLock() = runTest {
        val coordinator = ImageDownloadCoordinator()
        val owner = async { coordinator.withLock("image") { CompletableDeferred<Unit>().await() } }
        runCurrent()
        val cancelled = async { coordinator.withLock("image") { error("不应执行") } }
        val release = CompletableDeferred<Unit>()
        val next = async { coordinator.withLock("image") { release.await() } }
        runCurrent()
        cancelled.cancel()
        owner.cancel()
        runCurrent()
        var entered = false
        val last = async { coordinator.withLock("image") { entered = true } }
        runCurrent()
        assertFalse(entered)
        release.complete(Unit)
        next.await()
        last.await()
        assertEquals(0, coordinator.size)
    }
}
