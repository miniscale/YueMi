package io.legado.app.ui.book.source.check

import java.net.URI
import io.legado.app.service.CheckSourcePauseGate
import io.legado.app.service.resolveCheckSourcePort
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CheckSourceCheckSupportTest {
    @Test
    fun `explicit port wins and protocol defaults are correct`() {
        assertEquals(8443, resolveCheckSourcePort(URI("https://example.com:8443/books")))
        assertEquals(443, resolveCheckSourcePort(URI("https://example.com/books")))
        assertEquals(80, resolveCheckSourcePort(URI("http://example.com/books")))
        assertEquals(8080, resolveCheckSourcePort(URI("http://example.com:8080/books")))
    }

    @Test
    fun `unsupported or missing protocol fails clearly`() {
        val unsupported = runCatching { resolveCheckSourcePort(URI("ftp://example.com/books")) }
            .exceptionOrNull()
        assertTrue(unsupported is IllegalArgumentException)
        assertTrue(unsupported?.message?.contains("不支持") == true)

        val missing = runCatching { resolveCheckSourcePort(URI("example.com/books")) }
            .exceptionOrNull()
        assertTrue(missing is IllegalArgumentException)
        assertTrue(missing?.message?.contains("协议") == true)
    }

    @Test
    fun `pause lets in flight work finish and resumes remaining items once`() = runTest {
        val gate = CheckSourcePauseGate()
        val started = mutableListOf<Int>()
        val completed = mutableListOf<Int>()
        val releaseFirst = CompletableDeferred<Unit>()
        // 单 worker 模拟 concurrency=1，第一项持有在途工作时由外部发出暂停。
        val worker = async(start = CoroutineStart.UNDISPATCHED) {
            for (item in 1..3) {
                gate.awaitIfPaused()
                started += item
                if (item == 1) releaseFirst.await()
                completed += item
            }
        }
        assertEquals(listOf(1), started)
        gate.pause()
        releaseFirst.complete(Unit)
        runCurrent()
        assertEquals(listOf(1), completed)
        assertEquals(listOf(1), started)
        assertFalse(worker.isCompleted)

        gate.resume()
        worker.await()
        assertEquals(listOf(1, 2, 3), started)
        assertEquals(listOf(1, 2, 3), completed)
    }

    @Test
    fun `duplicate result replaces contribution instead of double counting`() {
        val accumulator = CheckStatisticsAccumulator()
        accumulator.record(result("source", success = true, respondTime = 100))
        accumulator.record(
            result(
                "source",
                success = false,
                respondTime = 300,
                errorType = ErrorType.TIMEOUT
            )
        )

        assertEquals(
            CheckStatistics(
                totalCount = 1,
                successCount = 0,
                failedCount = 1,
                timeoutCount = 1,
                avgRespondTime = 300
            ),
            accumulator.snapshot()
        )
    }

    @Test
    fun `incremental benchmark processes each event once for representative sizes`() {
        val accumulator = CheckStatisticsAccumulator()
        listOf(100, 1_000, 10_000).forEach { size ->
            accumulator.clear()
            repeat(size) { index ->
                accumulator.record(result("source-$index", success = index % 2 == 0, respondTime = index.toLong()))
            }
            assertEquals(size, accumulator.updateCount)
            assertEquals(size, accumulator.snapshot().totalCount)
        }
    }

    private fun result(
        sourceUrl: String,
        success: Boolean,
        respondTime: Long,
        errorType: ErrorType = if (success) ErrorType.NONE else ErrorType.NETWORK_ERROR
    ) = CheckResult(
        sourceUrl = sourceUrl,
        sourceName = sourceUrl,
        isSuccess = success,
        respondTime = respondTime,
        errorType = errorType
    )
}
