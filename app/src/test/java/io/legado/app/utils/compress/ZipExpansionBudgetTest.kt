package io.legado.app.utils.compress

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ZipExpansionBudgetTest {
    private fun archive(vararg entries: Pair<String, ByteArray>): ByteArray =
        ByteArrayOutputStream().also { bytes ->
            ZipOutputStream(bytes).use { zip ->
                entries.forEach { (name, data) ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(data)
                    zip.closeEntry()
                }
            }
        }.toByteArray()

    private fun withDir(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("zip-budget").toFile()
        try { block(dir) } finally { dir.deleteRecursively() }
    }

    @Test fun actualBytesRejectHighlyCompressibleEntry() = withDir { dir ->
        val bytes = archive("large" to ByteArray(1024 * 1024))
        assertThrows(java.io.IOException::class.java) {
            ZipUtils.unZipToPath(ByteArrayInputStream(bytes), dir,
                limits = ZipUtils.ExtractionLimits(65536, 65536, 10))
        }
        assertFalse(File(dir, "large").exists())
    }

    @Test fun skippedAndDirectoryPayloadsConsumeBudget() = withDir { dir ->
        for (name in listOf("skip", "folder/")) {
            assertThrows(java.io.IOException::class.java) {
                ZipUtils.unZipToPath(ByteArrayInputStream(archive(name to ByteArray(100))), dir,
                    filter = { false }, limits = ZipUtils.ExtractionLimits(64, 64, 10))
            }
        }
    }

    @Test fun emptyDirectoriesCountAsEntries() = withDir { dir ->
        assertThrows(java.io.IOException::class.java) {
            ZipUtils.unZipToPath(ByteArrayInputStream(archive("a/" to byteArrayOf(), "b/" to byteArrayOf())),
                dir, limits = ZipUtils.ExtractionLimits(100, 100, 1))
        }
    }

    @Test fun cumulativeBytesAndCancellationAreChecked() = withDir { dir ->
        val bytes = archive("a" to ByteArray(40), "b" to ByteArray(40))
        assertThrows(java.io.IOException::class.java) {
            ZipUtils.unZipToPath(ByteArrayInputStream(bytes), dir,
                limits = ZipUtils.ExtractionLimits(100, 60, 10))
        }
        var checks = 0
        assertThrows(CancellationException::class.java) {
            ZipUtils.unZipToPath(ByteArrayInputStream(archive("cancel" to ByteArray(100000))), dir,
                limits = ZipUtils.ExtractionLimits(),
                checkCancelled = { if (++checks > 3) throw CancellationException() })
        }
        assertFalse(File(dir, "cancel").exists())
    }

    @Test fun ordinaryArchiveAndFilterRemainCompatible() = withDir { dir ->
        val files = ZipUtils.unZipToPath(ByteArrayInputStream(archive("dir/a" to "ok".toByteArray(),
            "skip" to ByteArray(12))), dir, filter = { it != "skip" })
        assertEquals(listOf(File(dir, "dir/a")), files)
        assertEquals("ok", files.single().readText())
        assertFalse(File(dir, "skip").exists())
    }
}
