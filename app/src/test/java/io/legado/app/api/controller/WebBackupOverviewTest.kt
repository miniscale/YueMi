package io.legado.app.api.controller

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WebBackupOverviewTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun capturedSizesSurviveStagingCleanupAndTotalMatchesDownload() {
        val staging = temporaryFolder.newFolder("staging")
        val json = File(staging, "bookshelf.json").apply { writeText("[{\"name\":\"测试书籍\"}]") }
        val archive = temporaryFolder.newFile("backup.zip").apply { writeBytes(ByteArray(17)) }
        val stagedBytes = json.length()
        val result = BackupController.captureBackupResult(archive) {
            BackupController.BackupOverview(
                "backup.zip", stagedBytes, 123L,
                listOf(BackupController.BackupItemInfo("bookshelf.json", "书架书籍", "", 1, json.length())),
            )
        }
        assertTrue(staging.deleteRecursively())
        assertEquals(stagedBytes, result.overview.items.single().size)
        assertTrue(result.overview.items.single().size > 0)
        assertEquals(archive.length(), result.overview.totalSize)
        assertEquals(123L, result.overview.createTime)
        assertEquals(archive, result.archive)
    }

    @Test
    fun totalUsesFinalEncryptedEnvelopeRatherThanUncompressedSum() {
        val archive = temporaryFolder.newFile("protected.zip").apply { writeBytes(ByteArray(53)) }
        val result = BackupController.captureBackupResult(archive) {
            BackupController.BackupOverview("backup.zip", 4096L, 456L, emptyList())
        }
        assertEquals(53L, result.overview.totalSize)
    }
}
