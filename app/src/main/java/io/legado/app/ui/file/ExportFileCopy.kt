package io.legado.app.ui.file

import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** Checks aliases before opening an output stream, which would truncate the source. */
internal fun copyExportFile(source: File, target: File, checkCancelled: () -> Unit) {
    checkCancelled()
    if (!source.isFile) throw java.io.FileNotFoundException("Export source is not a file: $source")
    source.inputStream().use { input ->
        checkCancelled()
        if (source.canonicalFile == target.canonicalFile) return
        copyExportStream(input, target.outputStream(), checkCancelled)
    }
}

/** SAF providers need not expose a filesystem identity; finish the snapshot before changing them. */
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

/** Owns both streams so failures and cancellation release file descriptors. */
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
