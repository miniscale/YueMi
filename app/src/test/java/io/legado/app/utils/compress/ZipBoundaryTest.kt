package io.legado.app.utils.compress

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ZipBoundaryTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `all extraction overloads reject sibling directory prefix escapes before writing`() {
        for (overload in 0..3) {
            val root = temporaryFolder.newFolder("file-$overload")
            val destination = File(root, "backup").apply { mkdirs() }
            val sibling = File(root, "backup2").apply { mkdirs() }
            val existing = File(sibling, "existing.txt").apply { writeText("original") }

            assertRejected(overload, root, destination, "../backup2/existing.txt")
            assertEquals("original", existing.readText())
            assertRejected(overload, root, destination, "../backup2/new.txt")
            assertFalse(File(sibling, "new.txt").exists())
        }
    }

    @Test
    fun `all extraction overloads reject escaping directory entries before creating directories`() {
        for (overload in 0..3) {
            val root = temporaryFolder.newFolder("directory-$overload")
            assertRejected(overload, root, File(root, "backup"), "../backup2/nested/")
            assertFalse(File(root, "backup2").exists())
        }
    }

    @Test
    fun `all extraction overloads reject ordinary parent traversal`() {
        for (overload in 0..3) {
            val root = temporaryFolder.newFolder("parent-$overload")
            assertRejected(overload, root, File(root, "backup"), "../outside.txt")
            assertFalse(File(root, "outside.txt").exists())
        }
    }

    @Test
    fun `all extraction overloads preserve nested and normalized in-bound paths`() {
        for (overload in 0..3) {
            val root = temporaryFolder.newFolder("valid-$overload")
            val destination = File(root, "backup${File.separator}")
            val archive = zip("./", "empty/", "nested/value.txt", "nested/../normalized.txt")
            val files = extract(overload, root, destination, archive)

            assertEquals(2, files.size)
            assertEquals("payload", File(destination, "nested/value.txt").readText())
            assertEquals("payload", File(destination, "normalized.txt").readText())
            assertTrue(File(destination, "empty").isDirectory)
        }
    }

    private fun assertRejected(overload: Int, root: File, destination: File, entry: String) {
        val failure = runCatching {
            extract(overload, root, destination, zip(entry))
        }.exceptionOrNull()
        assertTrue("Overload $overload must reject $entry, got $failure", failure is SecurityException)
    }

    private fun extract(overload: Int, root: File, destination: File, archive: ByteArray): List<File> {
        return when (overload) {
            0 -> ZipUtils.unZipToPath(ByteArrayInputStream(archive), destination)
            1 -> ZipUtils.unZipToPath(ByteArrayInputStream(archive), destination.path)
            else -> {
                val source = File(root, "archive.zip").apply { writeBytes(archive) }
                if (overload == 2) {
                    ZipUtils.unZipToPath(source, destination)
                } else {
                    ZipUtils.unZipToPath(source, destination.path)
                }
            }
        }
    }

    private fun zip(vararg entries: String): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { output ->
            for (name in entries) {
                output.putNextEntry(ZipEntry(name))
                if (!name.endsWith('/')) output.write("payload".toByteArray())
                output.closeEntry()
            }
        }
        return bytes.toByteArray()
    }
}
