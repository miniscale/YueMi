package io.legado.app.data.repository

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverZipExtractorTest {
    @Test
    fun validArchiveAndNestedNames() = inDirectory { dir ->
        val files = CoverZipExtractor.extract(archive("../cover.png" to 12), dir, { true })
        assertEquals(1, files.size)
        assertEquals(dir.canonicalFile, requireNotNull(files.single().parentFile).canonicalFile)
    }

    @Test
    fun actualExpandedBytesAreLimitedAndCleaned() = inDirectory { dir ->
        rejects { CoverZipExtractor.extract(archive("bomb.png" to 1024), dir, { true }, maxImageBytes = 32) }
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun productionLimitStopsHighlyCompressedBomb() = inDirectory { dir ->
        rejects { CoverZipExtractor.extract(archive("oversize.png" to (16 * 1024 * 1024 + 1)), dir, { true }) }
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun cumulativeBytesAcrossImagesAreLimited() = inDirectory { dir ->
        rejects { CoverZipExtractor.extract(archive("a.png" to 24, "b.png" to 24), dir, { true }, maxTotalBytes = 32) }
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun ignoredEntriesAlsoConsumeBudget() = inDirectory { dir ->
        rejects { CoverZipExtractor.extract(archive("ignored.txt" to 1024), dir, { true }, maxTotalBytes = 32) }
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun invalidImageAndCancellationCleanPartialFiles() = inDirectory { dir ->
        rejects { CoverZipExtractor.extract(archive("fake.png" to 12), dir, { false }) }
        assertTrue(dir.listFiles().orEmpty().isEmpty())
        var checks = 0
        rejects { CoverZipExtractor.extract(archive("cover.png" to 12), dir, { true }, checkActive = {
            if (++checks > 1) throw IllegalStateException("cancelled")
        }) }
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun excessiveEntryAndImageCountsFail() = inDirectory { dir ->
        val bytes = archive("a.png" to 1, "b.png" to 1)
        rejects { CoverZipExtractor.extract(bytes, dir, { true }, maxEntries = 1) }
        rejects { CoverZipExtractor.extract(archive("a.png" to 1, "b.png" to 1), dir, { true }, maxImages = 1) }
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    private fun rejects(block: () -> Unit) {
        var failed = false
        try { block() } catch (_: Exception) { failed = true }
        assertTrue("应拒绝不安全归档", failed)
    }

    private fun archive(vararg entries: Pair<String, Int>): ByteArrayInputStream {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            entries.forEach { (name, size) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(ByteArray(size))
                zip.closeEntry()
            }
        }
        return ByteArrayInputStream(bytes.toByteArray())
    }

    private fun inDirectory(block: (File) -> Unit) {
        val dir = kotlin.io.path.createTempDirectory("cover-zip-test").toFile()
        try { block(dir) } finally { dir.deleteRecursively() }
    }
}
