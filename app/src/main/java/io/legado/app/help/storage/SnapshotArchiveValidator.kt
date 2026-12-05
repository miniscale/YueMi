package io.legado.app.help.storage

import io.legado.app.utils.GSON
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipFile

/** 快照发布和重试前检查可读性、清单及每个文件的实际 CRC，避免把损坏的 ZIP 当作回滚保护。 */
internal object SnapshotArchiveValidator {
    suspend fun validate(file: File): Boolean {
        if (!file.isFile || file.length() == 0L) return false
        ZipFile(file).use { zip ->
            val manifestEntry = zip.getEntry(BackupManifest.FILE_NAME) ?: return false
            val manifest = zip.getInputStream(manifestEntry).bufferedReader().use {
                GSON.fromJson(it, BackupManifest::class.java)
            } ?: return false
            if (manifest.format != BackupManifest.FORMAT_V2 || manifest.entries.isEmpty()) return false
            val entries = zip.entries()
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                val crc = CRC32()
                var size = 0L
                zip.getInputStream(entry).use { input ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        crc.update(buffer, 0, count)
                        size += count
                    }
                }
                if (size != entry.size || crc.value != entry.crc) return false
            }
            return manifest.entries.all { expected ->
                val entry = zip.getEntry(expected.name)
                entry != null && !entry.isDirectory && entry.size == expected.size && entry.crc == expected.crc32
            }
        }
    }
}
