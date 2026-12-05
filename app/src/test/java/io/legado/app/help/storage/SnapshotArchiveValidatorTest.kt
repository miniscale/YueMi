package io.legado.app.help.storage

import io.legado.app.utils.GSON
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SnapshotArchiveValidatorTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun validatesManifestAndActualPayload() = runTest {
        assertTrue(SnapshotArchiveValidator.validate(archive("valid.zip", "[]")))
        assertFalse(SnapshotArchiveValidator.validate(archive("wrong-crc.zip", "[]", wrongCrc = true)))
        assertFalse(SnapshotArchiveValidator.validate(archive("missing.zip", "[]", includePayload = false)))
    }

    @Test fun emptyFileAndNonArchiveCannotProtectRestore() = runTest {
        assertFalse(SnapshotArchiveValidator.validate(folder.newFile("empty.zip")))
        val invalid = folder.newFile("invalid.zip").apply { writeText("invalid") }
        val session = RestoreSession("source", "digest", null, RestorePolicy.Merge, snapshotRequired = true)
        val result = RestoreSnapshotGuard.prepare(session, { invalid }, SnapshotArchiveValidator::validate)
        assertNotNull(result.failure)
        assertNull(result.session.snapshotPath)
    }

    private fun archive(name: String, payload: String, wrongCrc: Boolean = false, includePayload: Boolean = true): File {
        val bytes = payload.toByteArray()
        val crc = CRC32().apply { update(bytes) }.value
        val manifest = BackupManifest(entries = listOf(BackupManifestEntry(
            name = "servers.json", kind = BackupManifest.KIND_DB,
            size = bytes.size.toLong(), crc32 = if (wrongCrc) crc + 1 else crc,
        )))
        val file = File(folder.root, name)
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry(BackupManifest.FILE_NAME))
            zip.write(GSON.toJson(manifest).toByteArray())
            zip.closeEntry()
            if (includePayload) {
                zip.putNextEntry(ZipEntry("servers.json"))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return file
    }
}
