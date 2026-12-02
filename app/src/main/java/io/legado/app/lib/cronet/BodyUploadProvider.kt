package io.legado.app.lib.cronet

import androidx.annotation.Keep
import okhttp3.RequestBody
import okio.Buffer
import org.chromium.net.UploadDataProvider
import org.chromium.net.UploadDataSink
import java.io.IOException
import java.nio.ByteBuffer

/** Buffers small request bodies, rebuilding the buffer only for an allowed replay. */
@Keep
class BodyUploadProvider(private val body: RequestBody) : UploadDataProvider(), AutoCloseable {
    private val buffer = Buffer()
    private var filled = false
    private var closed = false
    private var failure: Exception? = null

    private fun fillBuffer() {
        failure?.let { throw it }
        if (filled) return
        filled = true
        try {
            body.writeTo(buffer)
        } catch (e: Exception) {
            buffer.clear()
            failure = e
            throw e
        }
    }

    override fun getLength(): Long = body.contentLength()

    override fun read(uploadDataSink: UploadDataSink, byteBuffer: ByteBuffer) {
        val finalChunk = try {
            check(!closed) { "Upload provider is closed" }
            require(byteBuffer.hasRemaining()) { "Cronet passed a buffer with no bytes remaining" }
            fillBuffer()
            val read = buffer.read(byteBuffer)
            val unknownLength = getLength() == -1L
            if (read == -1 && !unknownLength) throw IOException("Unexpected end of upload body")
            unknownLength && read == -1
        } catch (e: Exception) {
            uploadDataSink.onReadError(e)
            return
        }
        // Keep callbacks outside the try: a throwing callback must not receive a second completion.
        uploadDataSink.onReadSucceeded(finalChunk)
    }

    override fun rewind(uploadDataSink: UploadDataSink) {
        try {
            check(!closed) { "Upload provider is closed" }
            check(!body.isOneShot()) { "OkHttp RequestBody is oneShot" }
            buffer.clear()
            filled = false
            failure = null
            fillBuffer()
        } catch (e: Exception) {
            uploadDataSink.onRewindError(e)
            return
        }
        uploadDataSink.onRewindSucceeded()
    }

    override fun close() {
        closed = true
        buffer.clear()
        super.close()
    }
}
