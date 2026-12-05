package io.legado.app.help.storage

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.concurrent.CancellationException

class BackupExportSecurityTest {
    @Test fun sensitiveSelectionsRequirePassword() {
        listOf("servers.json", "config.xml").forEach { file ->
            assertThrows(IllegalArgumentException::class.java) {
                BackupExportSecurity.checkPassword(listOf(file), false, null)
            }
        }
        BackupExportSecurity.checkPassword(listOf("bookshelf.json"), false, null)
        BackupExportSecurity.checkPassword(
            listOf("servers.json", "config.xml"), false, null,
            hasServers = false, hasWebDavPassword = false,
        )
        assertThrows(IllegalArgumentException::class.java) {
            BackupExportSecurity.checkPassword(listOf("bookshelf.json"), true, "")
        }
    }

    @Test fun explicitSwitchAndAllExportBoundariesShareProtection() {
        val dir = kotlin.io.path.createTempDirectory("export-security").toFile()
        try {
            listOf("local", "web", "selective").forEach { exit ->
                val file = File(dir, exit).apply { writeText("zip-content") }
                BackupExportSecurity.protectArchive(file, false, "password")
                assertEquals("zip-content", file.readText())
                BackupExportSecurity.protectArchive(file, true, "password")
                assertTrue(BackupCrypto.isEncrypted(file))
                val output = File(dir, "$exit-restored")
                BackupCrypto.decrypt(file, output, "password")
                assertEquals("zip-content", output.readText())
            }
        } finally { dir.deleteRecursively() }
    }

    @Test fun cancelledArchiveRemovesPlaintextAndPartialOutput() {
        val dir = kotlin.io.path.createTempDirectory("export-cancel").toFile()
        try {
            val file = File(dir, "archive").apply { writeText("private") }
            var checks = 0
            assertThrows(CancellationException::class.java) {
                BackupExportSecurity.protectArchive(file, true, "password") {
                    if (++checks >= 3) throw CancellationException("cancel")
                }
            }
            assertFalse(file.exists())
            assertTrue(dir.listFiles()!!.isEmpty())
        } finally { dir.deleteRecursively() }
    }
}
