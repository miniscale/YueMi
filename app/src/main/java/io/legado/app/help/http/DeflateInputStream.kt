package io.legado.app.help.http

import java.io.InputStream
import java.io.PushbackInputStream
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream

/** 只预读两个字节识别 RFC 1950 头，保留未封装 DEFLATE；不缓存整份网络正文。 */
internal fun deflateInputStream(input: InputStream): InputStream {
    val source = PushbackInputStream(input, 2)
    try {
        val first = source.read()
        val second = source.read()
        if (second >= 0) source.unread(second)
        if (first >= 0) source.unread(first)
        val wrapped = first >= 0 && second >= 0 &&
            (first and 0x0f) == 8 && (first ushr 4) <= 7 &&
            ((first shl 8) + second) % 31 == 0
        val inflater = Inflater(!wrapped)
        return object : InflaterInputStream(source, inflater) {
            override fun close() {
                try {
                    super.close()
                } finally {
                    // 显式传入的解码器由调用方释放原生资源。
                    inflater.end()
                }
            }
        }
    } catch (error: Throwable) {
        source.close()
        throw error
    }
}
