package io.legado.app.utils.compress

import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class LibArchiveBoundaryTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder(
        InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
    )

    @Test
    fun siblingPrefixFileEntriesCannotCreateOrOverwriteFiles() {
        val root = temporaryFolder.newFolder()
        val destination = File(root, "backup")
        val sibling = File(root, "backup-escape").apply { mkdirs() }
        val existing = File(sibling, "existing.txt").apply { writeText("original") }
        assertRejected(root, destination, "../backup-escape/existing.txt")
        assertEquals("original", existing.readText())
        assertRejected(root, destination, "../backup-escape/new.txt")
        assertFalse(File(sibling, "new.txt").exists())
    }

    @Test
    fun escapingFileAndDirectoryEntriesAreRejectedBeforeCreatingParents() {
        for (entry in listOf(
            "../backup-escape/nested/book.txt", "../backup-escape/nested/",
            "../outside/book.txt", "../outside/nested/"
        )) {
            val root = temporaryFolder.newFolder()
            assertRejected(root, File(root, "backup"), entry)
            assertFalse(File(root, "backup-escape").exists())
            assertFalse(File(root, "outside").exists())
        }
    }

    @Test
    fun nestedNormalizedAndRootDirectoryEntriesRemainSupported() {
        val root = temporaryFolder.newFolder()
        val destination = File(root, "backup").apply { mkdirs() }
        val files = extract(root, destination,
            "./", "empty/", "nested/book.txt", "nested/../normalized.txt")
        assertEquals(2, files.size)
        assertEquals("payload", File(destination, "nested/book.txt").readText())
        assertEquals("payload", File(destination, "normalized.txt").readText())
        assertTrue(File(destination, "empty").isDirectory)
    }

    private fun assertRejected(root: File, destination: File, entry: String) {
        val failure = runCatching { extract(root, destination, entry) }.exceptionOrNull()
        assertTrue("Must reject $entry, got $failure", failure is SecurityException)
    }

    private fun extract(root: File, destination: File, vararg entries: String): List<File> {
        val archive = File(root, "fixture.zip")
        ZipOutputStream(archive.outputStream()).use { output ->
            for (entry in entries) {
                output.putNextEntry(ZipEntry(entry))
                if (!entry.endsWith('/')) output.write("payload".toByteArray())
                output.closeEntry()
            }
        }
        return ParcelFileDescriptor.open(archive, ParcelFileDescriptor.MODE_READ_ONLY).use {
            LibArchiveUtils.unArchive(it, destination)
        }
    }
}
