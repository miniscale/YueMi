package io.legado.app.utils

import java.io.InputStream
import java.util.*

/** 仅探测 JSON 对象或数组的首尾标记，调用后关闭流；完整校验由导入器处理。 */
fun InputStream?.isJson(): Boolean {
    this ?: return false
    use { input ->
        val bytes = ByteArray(DEFAULT_BUFFER_SIZE)
        var close = -1
        var last = -1
        while (true) {
            val size = input.read(bytes)
            if (size <= 0) break
            if (close == -1) {
                val first = (0 until size).firstOrNull { bytes[it].toInt() > 32 || bytes[it] < 0 }
                    ?: continue
                close = when (bytes[first].toInt()) {
                    '['.code -> ']'.code
                    '{'.code -> '}'.code
                    else -> return false
                }
                // 普通文件跳至尾块；管道流 available() 可能为 0，仍须循环读到 EOF。
                val skip = input.available().toLong() - bytes.size
                if (skip > 0) input.skip(skip)
            }
            for (i in size - 1 downTo 0) {
                val value = bytes[i].toInt() and 0xff
                if (value > 32) {
                    last = value
                    break
                }
            }
        }
        return close != -1 && last == close
    }
}

fun InputStream?.contains(str: String): Boolean {
    this ?: return false
    this.use {
        val scanner = Scanner(it)
        return scanner.findWithinHorizon(str, 0) != null
    }
}
