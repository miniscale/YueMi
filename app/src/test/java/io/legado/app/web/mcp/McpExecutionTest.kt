package io.legado.app.web.mcp

import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class McpExecutionTest {
    @Test
    fun closingOldSessionDoesNotCancelNewSession() {
        val old = McpExecution.Session()
        val fresh = McpExecution.Session()
        val entered = CountDownLatch(1)
        val release = CompletableDeferred<Unit>()
        val executor = Executors.newSingleThreadExecutor()
        try {
            val request = executor.submit<String> {
                fresh.request { entered.countDown(); release.await(); "new service" }
            }
            assertTrue(entered.await(10, TimeUnit.SECONDS))
            old.close()
            assertTrue(runCatching { old.request { "must not run" } }.isFailure)
            release.complete(Unit)
            assertEquals("new service", request.get(10, TimeUnit.SECONDS))
        } finally {
            old.close()
            fresh.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun registrationRacingWithCloseCannotEscapeCancellation() {
        val executor = Executors.newFixedThreadPool(2)
        try {
            repeat(40) {
                val session = McpExecution.Session()
                val start = CountDownLatch(1)
                val release = CompletableDeferred<Unit>()
                val request = executor.submit<Boolean> {
                    start.await()
                    runCatching { session.request { release.await() } }.isFailure
                }
                val stop = executor.submit<Unit> { start.await(); session.close() }
                start.countDown()
                stop.get(10, TimeUnit.SECONDS)
                assertTrue(request.get(10, TimeUnit.SECONDS))
                assertTrue(runCatching { session.request { "must not run" } }.isFailure)
            }
            assertEquals("budget intact", McpExecution.request { "budget intact" })
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun budgetRejectsFifthTaskAndCancelReleasesAllSlots() {
        val executor = Executors.newFixedThreadPool(4)
        val entered = CountDownLatch(4)
        val release = CompletableDeferred<Unit>()
        val session = McpExecution.Session()
        try {
            val tasks = (1..4).map {
                executor.submit<Boolean> {
                    runCatching { session.request { entered.countDown(); release.await() } }.isFailure
                }
            }
            assertTrue(entered.await(10, TimeUnit.SECONDS))
            assertTrue(runCatching { McpExecution.request { error("must not start") } }.exceptionOrNull() is IllegalStateException)
            session.close()
            tasks.forEach { assertTrue(it.get(10, TimeUnit.SECONDS)) }
            assertEquals("done", McpExecution.request { "done" })
        } finally {
            release.complete(Unit)
            session.close()
            executor.shutdownNow()
        }
    }
}
