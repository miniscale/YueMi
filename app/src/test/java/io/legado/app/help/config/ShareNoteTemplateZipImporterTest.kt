package io.legado.app.help.config

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 使用真实 ZIP 流验证预算和独占目录的失败清理。 */
class ShareNoteTemplateZipImporterTest {
    private fun archive(vararg entries: Pair<String, Int>): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            entries.forEach { (name, size) ->
                zip.putNextEntry(ZipEntry(name))
                val block = ByteArray(8192)
                var remaining = size
                while (remaining > 0) {
                    val n = minOf(remaining, block.size)
                    zip.write(block, 0, n)
                    remaining -= n
                }
                zip.closeEntry()
            }
        }
        return bytes.toByteArray()
    }

    private fun inRoot(block: (File) -> Unit) {
        val root = Files.createTempDirectory("share-template-test-").toFile()
        try { block(root) } finally { root.deleteRecursively() }
    }

    @Test fun htmlLimitIsCheckedAfterRealZipExtraction() = inRoot { root ->
        val work = ShareNoteTemplateZipImporter.createWorkDirectory(root)
        val files = ShareNoteTemplateZipImporter.extract(ByteArrayInputStream(archive("template.html" to 1048577)), work)
        assertThrows(IllegalArgumentException::class.java) { ShareNoteTemplateZipImporter.readHtml(files.single()) }
        files.single().writeBytes(ByteArray(1048576))
        assertEquals(1048576, ShareNoteTemplateZipImporter.readHtml(files.single()).length)
    }

    @Test fun traversalAndEntryCountCleanOnlyOwnedWork() = inRoot { root ->
        val other = File(root, "other").apply { mkdir() }
        File(other, "keep").writeText("keep")
        for (bytes in listOf(archive("../escape" to 1), archive(*Array(1025) { "entry-$it" to 0 }))) {
            val work = ShareNoteTemplateZipImporter.createWorkDirectory(root)
            assertThrows(IllegalArgumentException::class.java) { ShareNoteTemplateZipImporter.extract(ByteArrayInputStream(bytes), work) }
            assertFalse(work.exists())
            assertEquals("keep", File(other, "keep").readText())
        }
    }

    @Test fun actualOutputBudgetIncludesDirectoryPayload() = inRoot { root ->
        for (name in listOf("large.bin", "directory/")) {
            val work = ShareNoteTemplateZipImporter.createWorkDirectory(root)
            assertThrows(IllegalArgumentException::class.java) {
                ShareNoteTemplateZipImporter.extract(ByteArrayInputStream(archive(name to (64 * 1024 * 1024 + 1))), work)
            }
            assertFalse(work.exists())
        }
    }

    @Test fun totalBudgetIncludesUnreferencedFiles() = inRoot { root ->
        val work = ShareNoteTemplateZipImporter.createWorkDirectory(root)
        val entries = Array(5) { "unused-$it" to (64 * 1024 * 1024) }
        assertThrows(IllegalArgumentException::class.java) {
            ShareNoteTemplateZipImporter.extract(ByteArrayInputStream(archive(*entries)), work)
        }
        assertFalse(work.exists())
    }

    @Test fun publicationDoesNotClobberExistingDirectoryAndRollsBackFailure() = inRoot { root ->
        val old = File(root, "note").apply { mkdir() }
        File(old, "keep").writeText("keep")
        assertThrows(IllegalStateException::class.java) {
            ShareNoteTemplateZipImporter.publish(root, "note") { target ->
                File(target, "partial").writeText("partial")
                error("copy failed")
            }
        }
        assertEquals(listOf("note"), root.list()!!.toList())
        val target = ShareNoteTemplateZipImporter.publish(root, "note") { File(it, "template.html").writeText("ok") }
        assertEquals("note_1", target.name)
        assertEquals("keep", File(old, "keep").readText())
        assertNotEquals(ShareNoteTemplateZipImporter.createWorkDirectory(root), ShareNoteTemplateZipImporter.createWorkDirectory(root))
    }
}
