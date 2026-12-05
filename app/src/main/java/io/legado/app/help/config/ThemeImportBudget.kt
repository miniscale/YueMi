package io.legado.app.help.config

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream

/** 主题包展开时统一按实际读取字节数计量，避免依赖压缩包声明的 size。 */
internal object ThemeImportBudget {
    const val MAX_ENTRY_BYTES = 64L * 1024 * 1024
    const val MAX_TOTAL_BYTES = 256L * 1024 * 1024
    const val MAX_ENTRIES = 1024

    fun copy(input: InputStream, output: OutputStream, limit: Long): Long {
        require(limit >= 0)
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return total
            val remaining = limit - total
            if (count.toLong() > remaining) {
                if (remaining > 0L) output.write(buffer, 0, remaining.toInt())
                throw IllegalArgumentException("Theme package exceeds expansion limit")
            }
            output.write(buffer, 0, count)
            total += count
        }
    }

    fun read(input: InputStream, limit: Long): ByteArray {
        val output = ByteArrayOutputStream(minOf(limit, 8192L).toInt())
        copy(input, output, limit)
        return output.toByteArray()
    }
}
