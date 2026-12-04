package io.legado.app.service

import io.legado.app.exception.NoStackTraceException
import java.io.InputStream
import java.io.PushbackInputStream

/**
 * 预读一个字节以拒绝空音频，再放回首字节；不依赖 Content-Length，也不整段缓冲音频。
 * 成功时由调用方关闭返回流，预读失败时在这里关闭底层响应流。
 */
internal fun requireTtsAudioStream(input: InputStream): InputStream {
    val stream = PushbackInputStream(input, 1)
    try {
        val first = stream.read()
        if (first == -1) throw NoStackTraceException("TTS服务器返回空音频")
        stream.unread(first)
        return stream
    } catch (failure: Throwable) {
        try {
            stream.close()
        } catch (closeFailure: Throwable) {
            if (closeFailure !== failure) failure.addSuppressed(closeFailure)
        }
        throw failure
    }
}
