package io.legado.app.web

import java.io.InputStream

internal class RequestBodyException(val tooLarge: Boolean, message: String) :
    IllegalArgumentException(message)

/** 限制内存中 JSON 请求体的大小；multipart 上传仍使用 NanoHTTPD 基于文件的解析器。 */
internal object RequestBodyReader {
    private const val MAX_JSON_BODY_BYTES = 32 * 1024 * 1024

    fun read(lengthHeader: String?, input: InputStream): String? {
        if (lengthHeader == null) return null
        if (lengthHeader.isEmpty() || lengthHeader.any { it !in '0'..'9' }) {
            throw RequestBodyException(false, "Invalid Content-Length")
        }
        val length = lengthHeader.toLongOrNull()
            ?: throw RequestBodyException(true, "Request body too large")
        if (length > MAX_JSON_BODY_BYTES) {
            throw RequestBodyException(true, "Request body exceeds 32 MiB")
        }
        if (length == 0L) return null
        val buffer = ByteArray(length.toInt())
        var offset = 0
        while (offset < buffer.size) {
            val read = input.read(buffer, offset, buffer.size - offset)
            if (read <= 0) throw RequestBodyException(false, "Incomplete request body")
            offset += read
        }
        return String(buffer, Charsets.UTF_8)
    }
}
