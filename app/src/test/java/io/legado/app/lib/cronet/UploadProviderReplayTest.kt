package io.legado.app.lib.cronet

import okhttp3.MediaType
import okhttp3.RequestBody
import okio.Buffer
import okio.BufferedSink
import org.chromium.net.UploadDataProvider
import org.chromium.net.UploadDataSink
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class UploadProviderReplayTest {
    private class Sink : UploadDataSink() {
        var reads = 0
        var rewinds = 0
        var errors = 0
        var finalChunk = false
        override fun onReadSucceeded(finalChunk: Boolean) { reads++; this.finalChunk = finalChunk }
        override fun onReadError(exception: Exception) { errors++ }
        override fun onRewindSucceeded() { rewinds++ }
        override fun onRewindError(exception: Exception) { errors++ }
        fun assertCompleted() = assertEquals(1, reads + rewinds + errors)
    }

    private class Body(val bytes: ByteArray, val oneShot: Boolean = false, val unknown: Boolean = false,
                       val fail: Boolean = false) : RequestBody() {
        var writes = 0
        override fun contentType(): MediaType? = null
        override fun contentLength() = if (unknown) -1L else bytes.size.toLong()
        override fun isOneShot() = oneShot
        override fun writeTo(sink: BufferedSink) {
            writes++
            if (fail) throw IOException("producer failed")
            sink.write(bytes)
        }
    }

    private fun withProviders(body: Body, block: (UploadDataProvider) -> Unit) {
        val executor = Executors.newSingleThreadExecutor()
        try {
            BodyUploadProvider(body).use(block)
            LargeBodyUploadProvider(body, executor).use(block)
        } finally {
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(3, TimeUnit.SECONDS))
        }
    }

    private fun readAll(provider: UploadDataProvider, size: Int): ByteArray {
        val output = Buffer()
        while (output.size < size) {
            val bytes = ByteBuffer.allocate(4096)
            val sink = Sink()
            provider.read(sink, bytes)
            sink.assertCompleted()
            assertEquals(0, sink.errors)
            bytes.flip()
            output.write(bytes)
        }
        return output.readByteArray()
    }

    @Test(timeout = 10000) fun replayAfterPartialAndCompleteReads() {
        val data = ByteArray(200000) { (it % 251).toByte() }
        withProviders(Body(data)) { provider ->
            readAll(provider, 4096)
            repeat(2) {
                val sink = Sink()
                provider.rewind(sink)
                sink.assertCompleted()
                assertEquals(1, sink.rewinds)
                assertArrayEquals(data, readAll(provider, data.size))
            }
        }
    }

    @Test(timeout = 10000) fun oneShotRewindReportsExactlyOneErrorWithoutWritingAgain() {
        val body = Body(ByteArray(100), oneShot = true)
        withProviders(body) { provider ->
            readAll(provider, 100)
            val before = body.writes
            val sink = Sink()
            provider.rewind(sink)
            sink.assertCompleted()
            assertEquals(1, sink.errors)
            assertEquals(before, body.writes)
        }
    }

    @Test(timeout = 10000) fun producerFailureReportsReadError() {
        withProviders(Body(ByteArray(100), fail = true)) { provider ->
            val sink = Sink()
            provider.read(sink, ByteBuffer.allocate(100))
            sink.assertCompleted()
            assertEquals(1, sink.errors)
        }
    }

    @Test(timeout = 10000) fun unknownLengthEndsWithFinalChunk() {
        withProviders(Body(ByteArray(13), unknown = true)) { provider ->
            readAll(provider, 13)
            val sink = Sink()
            provider.read(sink, ByteBuffer.allocate(10))
            sink.assertCompleted()
            assertEquals(1, sink.reads)
            assertTrue(sink.finalChunk)
        }
    }

    @Test(timeout = 10000) fun closeReleasesBlockedProducerAndRejectsFurtherReads() {
        withProviders(Body(ByteArray(200000))) { provider ->
            readAll(provider, 4096)
            provider.close()
            val sink = Sink()
            provider.read(sink, ByteBuffer.allocate(10))
            sink.assertCompleted()
            assertEquals(1, sink.errors)
        }
    }
}
