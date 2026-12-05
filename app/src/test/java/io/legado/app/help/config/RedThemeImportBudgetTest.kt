package io.legado.app.help.config

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** 使用真实压缩流进入导入边界，避免只测普通字节数组而遗漏解压路径。 */
class RedThemeImportBudgetTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun rawAndRedGzipAcceptExactManifestBudgetAndRejectOneExtraByte() {
        for (red in listOf(false, true)) {
            val exact = gzipFile("exact-$red", ApplicationThemeManager.maxManifestBytes, red)
            assertEquals(ApplicationThemeManager.maxManifestBytes.toInt(), RedAssetPackage.gzipJsonPayload(exact)!!.length)
            val oversized = gzipFile("oversized-$red", ApplicationThemeManager.maxManifestBytes + 1, red)
            assertThrows(IllegalArgumentException::class.java) { RedAssetPackage.gzipJsonPayload(oversized) }
        }
    }

    @Test
    fun unreferencedEntriesStillConsumeEntryCountAndFailureCleansExtraction() = runTest {
        val archive = zipFile("entries.zip", List(ThemeImportBudget.MAX_ENTRIES) { "unused-$it" to 0L })
        rejectZipAndCheckCleanup(archive, "Theme package has too many entries")
    }

    @Test
    fun unreferencedEntryCannotExceedActualExpandedBudget() = runTest {
        val archive = zipFile("entry.zip", listOf("unused" to ThemeImportBudget.MAX_ENTRY_BYTES + 1))
        rejectZipAndCheckCleanup(archive, "Theme package exceeds expansion limit")
    }

    @Test
    fun individuallyValidEntriesCannotExceedTotalExpandedBudget() = runTest {
        // 四个资源各自恰好达单项预算，加上清单后超过包级预算。
        val archive = zipFile("total.zip", List(4) { "unused-$it" to ThemeImportBudget.MAX_ENTRY_BYTES })
        rejectZipAndCheckCleanup(archive, "Theme package exceeds expansion limit")
    }

    private suspend fun rejectZipAndCheckCleanup(archive: File, expectedMessage: String) {
        val staging = folder.newFolder()
        ZipFile(archive).use { zip ->
            try {
                RedThemeImporter.import(zip, staging, zip.getEntry("theme.json"), null)
                throw AssertionError("Oversized archive reached theme commit")
            } catch (failure: IllegalArgumentException) {
                assertEquals(expectedMessage, failure.message)
            }
        }
        assertTrue("Failed import left extracted resources", staging.listFiles()!!.isEmpty())
    }

    private fun gzipFile(name: String, bytes: Long, red: Boolean): File = folder.newFile(name).apply {
        outputStream().use { output ->
            if (red) output.write(byteArrayOf(82, 69, 68, 4))
            GZIPOutputStream(output).use { writeZeros(it, bytes) }
        }
    }

    private fun zipFile(name: String, resources: List<Pair<String, Long>>): File = folder.newFile(name).apply {
        ZipOutputStream(outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("theme.json"))
            zip.write("{\"name\":\"budget regression\"}".toByteArray())
            zip.closeEntry()
            for ((entry, bytes) in resources) {
                zip.putNextEntry(ZipEntry(entry))
                writeZeros(zip, bytes)
                zip.closeEntry()
            }
        }
    }

    private fun writeZeros(output: java.io.OutputStream, bytes: Long) {
        val buffer = ByteArray(8192)
        var remaining = bytes
        while (remaining > 0) {
            val count = minOf(remaining, buffer.size.toLong()).toInt()
            output.write(buffer, 0, count)
            remaining -= count
        }
    }
}
