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
 * 每次上传尝试都通过各自的有界管道流式传输。回退会取消旧管道和生产任务；
 * 生产任务锁可防止重放在旧的 writeTo 调用退出前再次调用 writeTo。
 * Cronet 串行调用提供器；生产任务只访问其捕获的上传尝试。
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
            // 在中断写入任务前，先唤醒因管道背压而阻塞的写入者。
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
                // 等待监视器锁的过程不可中断：已取消的排队上传尝试
                // 不得在前一个生产任务释放锁后调用 writeTo。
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
            // 延迟到读取时再启动，避免写入者在 Cronet 就绪前填满新管道。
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
