package io.legado.app.ui.file

import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** 打开输出流前检查规范路径是否相同，避免同一文件因输出流截断而丢失源内容。 */
internal fun copyExportFile(source: File, target: File, checkCancelled: () -> Unit) {
    checkCancelled()
    if (!source.isFile) throw java.io.FileNotFoundException("Export source is not a file: $source")
    source.inputStream().use { input ->
        checkCancelled()
        if (source.canonicalFile == target.canonicalFile) return
        copyExportStream(input, target.outputStream(), checkCancelled)
    }
}

/** SAF 提供方未必暴露文件系统标识，因此在写入目标前先完成源文件快照。 */
internal fun <T> withExportFileSnapshot(
    source: File,
    cacheDirectory: File,
    checkCancelled: () -> Unit,
    export: (File) -> T
): T {
    checkCancelled()
    val snapshot = File.createTempFile("export-", ".tmp", cacheDirectory)
    try {
        copyExportFile(source, snapshot, checkCancelled)
        checkCancelled()
        return export(snapshot)
    } finally {
        snapshot.delete()
    }
}

/** 托管输入、输出流，确保发生异常或取消时释放文件描述符。 */
internal fun copyExportStream(input: InputStream, output: OutputStream, checkCancelled: () -> Unit) {
    input.use { source ->
        output.use { target ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                checkCancelled()
                val count = source.read(buffer)
                if (count < 0) break
                target.write(buffer, 0, count)
            }
            checkCancelled()
        }
    }
}
