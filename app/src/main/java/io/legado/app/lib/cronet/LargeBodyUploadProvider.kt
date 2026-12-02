package io.legado.app.lib.cronet

import androidx.annotation.Keep
import okhttp3.RequestBody
import okio.Pipe
import okio.buffer
import org.chromium.net.UploadDataProvider
import org.chromium.net.UploadDataSink
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future

/**
 * Streams each upload attempt through its own bounded pipe. Rewind cancels the old pipe and
 * producer; a producer lock prevents replay from calling writeTo while the old call unwinds.
 * Cronet serializes provider calls; the producer only touches its captured attempt.
 */
@Keep
class LargeBodyUploadProvider(
    private val body: RequestBody,
    private val executorService: ExecutorService
) : UploadDataProvider(), AutoCloseable {
    private class Attempt {
        val pipe = Pipe(BUFFER_SIZE.toLong())
        val source = pipe.source.buffer()
        var producer: Future<*>? = null
        @Volatile var failure: Exception? = null
        @Volatile var cancelled = false

        fun cancel() {
            cancelled = true
            // Wake a writer blocked by pipe backpressure before interrupting its task.
            pipe.cancel()
            producer?.cancel(true)
            source.close()
        }
    }

    private val producerLock = Any()
    private var attempt: Attempt? = null
    private var closed = false

    override fun getLength(): Long = body.contentLength()

    private fun startAttempt(): Attempt {
        val current = Attempt()
        attempt = current
        current.producer = executorService.submit {
            synchronized(producerLock) {
                // Waiting for a monitor is not interruptible: a cancelled queued attempt must
                // not call writeTo after the previous producer releases the lock.
                if (current.cancelled) return@submit
                try {
                    current.pipe.sink.buffer().use { sink ->
                        body.writeTo(sink)
                    }
                } catch (e: Exception) {
                    current.failure = e
                    current.pipe.cancel()
                }
            }
        }
        return current
    }

    override fun read(uploadDataSink: UploadDataSink, byteBuffer: ByteBuffer) {
        val finalChunk = try {
            check(!closed) { "Upload provider is closed" }
            require(byteBuffer.hasRemaining()) { "Cronet passed a buffer with no bytes remaining" }
            val current = attempt ?: startAttempt()
            val read = try {
                current.source.read(byteBuffer)
            } catch (e: Exception) {
                throw current.failure ?: e
            }
            current.failure?.let { throw it }
            val unknownLength = getLength() == -1L
            if (read == -1 && !unknownLength) throw IOException("Unexpected end of upload body")
            unknownLength && read == -1
        } catch (e: Exception) {
            uploadDataSink.onReadError(e)
            return
        }
        uploadDataSink.onReadSucceeded(finalChunk)
    }

    override fun rewind(uploadDataSink: UploadDataSink) {
        try {
            check(!closed) { "Upload provider is closed" }
            check(!body.isOneShot()) { "OkHttp RequestBody is oneShot" }
            attempt?.cancel()
            attempt = null
            // Start lazily on read: no writer can fill the new pipe before Cronet is ready.
        } catch (e: Exception) {
            uploadDataSink.onRewindError(e)
            return
        }
        uploadDataSink.onRewindSucceeded()
    }

    override fun close() {
        if (closed) return
        closed = true
        attempt?.cancel()
        attempt = null
        super.close()
    }
}
