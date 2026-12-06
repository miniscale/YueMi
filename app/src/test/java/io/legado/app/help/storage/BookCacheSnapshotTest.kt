package io.legado.app.help.storage

import io.legado.app.help.book.ManagedChapterCache
import io.legado.app.help.book.BookCacheSnapshot
import io.legado.app.data.entities.BookChapter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BookCacheSnapshotTest {
    private val root = Files.createTempDirectory("book-cache-snapshot").toFile()
    private val bookDir = File(root, "book")
    private val exportDir = File(root, "export")
    private val source = File(root, "managed-source.txt").apply { writeText("managed chapter") }

    @After
    fun tearDown() {
        ManagedChapterCache.clearAll(root)
    }

    @Test
    fun `materialization includes legacy and committed managed data in legacy layout only`() {
        bookDir.mkdirs()
        val legacy = File(bookDir, "00001-legacyhash.nb").apply { writeText("legacy chapter") }
        File(bookDir, "00001-legacyhash.nr").writeText("")
        File(bookDir, "images/cover.jpg").apply { parentFile!!.mkdirs(); writeText("legacy image") }
        ManagedChapterCache.publish(
            bookDir,
            ManagedChapterCache.Kind.TEXT,
            "00002-managedhash.nb",
            source,
            ManagedChapterCache.Metadata(chapterUrl = "chapter-2", index = 2, title = "托管章节"),
            nrPresent = true,
        )
        ManagedChapterCache.publish(
            bookDir,
            ManagedChapterCache.Kind.IMAGE,
            "managed.jpg",
            source,
        )

        val snapshot = BookCacheSnapshot.materialize(bookDir, exportDir)

        assertEquals(listOf("00001-legacyhash.nb", "00002-managedhash.nb"), snapshot.chapters.map { it.fileName })
        assertEquals("legacy chapter", File(exportDir, legacy.name).readText())
        assertEquals("managed chapter", File(exportDir, "00002-managedhash.nb").readText())
        assertTrue(File(exportDir, "00002-managedhash.nr").isFile)
        assertEquals("legacy image", File(exportDir, "images/cover.jpg").readText())
        assertEquals("managed chapter", File(exportDir, "images/managed.jpg").readText())
        assertFalse(File(exportDir, ManagedChapterCache.DIRECTORY_NAME).exists())
        assertFalse(exportDir.walkTopDown().any { it.name == "record" || it.name == "commit" || it.name == "payload" })
    }

    @Test
    fun `legacy representation wins and partial managed entries are omitted`() {
        bookDir.mkdirs()
        File(bookDir, "00003-samehash.nb").writeText("legacy wins")
        // 没有完成记录的独立 reservation 不能进入快照。
        val partial = ManagedChapterCache.entryDirectory(
            bookDir,
            ManagedChapterCache.Kind.TEXT,
            "00004-partialhash.nb",
        )
        partial.parentFile!!.mkdirs()
        partial.mkdir()
        File(partial, "owner-token").apply { mkdirs() }.resolve("payload").writeText("not committed")

        val snapshot = BookCacheSnapshot.materialize(bookDir, exportDir)

        assertEquals(listOf("00003-samehash.nb"), snapshot.chapters.map { it.fileName })
        assertEquals("legacy wins", File(exportDir, "00003-samehash.nb").readText())
        assertFalse(File(exportDir, "00004-partialhash.nb").exists())
        assertFalse(File(exportDir, ManagedChapterCache.DIRECTORY_NAME).exists())
    }

    @Test
    fun `existing empty legacy current blocks managed fallback and history`() {
        bookDir.mkdirs()
        ManagedChapterCache.publish(bookDir, ManagedChapterCache.Kind.TEXT, "00001-current.nb", source)
        File(bookDir, "00001-current.nb").writeText("")
        File(bookDir, "00001-history.nb").writeText("history")
        val selected = BookCacheSnapshot.resolveText(bookDir, "00001-current.nb", historicalNames = listOf("00001-history.nb"))
        assertEquals(File(bookDir, "00001-current.nb"), selected?.file)
        assertEquals(0L, selected!!.file.length())
    }

    @Test
    fun `legacy historical precedes committed managed current`() {
        bookDir.mkdirs()
        ManagedChapterCache.publish(bookDir, ManagedChapterCache.Kind.TEXT, "00001-current.nb", source)
        val legacyHistory = File(bookDir, "00001-history.nb").apply { writeText("history") }
        val selected = BookCacheSnapshot.resolveText(bookDir, "00001-current.nb", historicalNames = listOf(legacyHistory.name))
        assertEquals(legacyHistory, selected?.file)
    }

    @Test
    fun `effective nr override is materialized instead of stale publish flag`() {
        ManagedChapterCache.publish(bookDir, ManagedChapterCache.Kind.TEXT, "00001-current.nb", source, nrPresent = true)
        ManagedChapterCache.setRemoveSameTitle(bookDir, "00001-current.nb", true)
        BookCacheSnapshot.materialize(bookDir, exportDir)
        assertFalse(File(exportDir, "00001-current.nr").exists())
    }

    @Test
    fun `reader accepts canonical aliases of the book directory`() {
        bookDir.mkdirs()
        File(bookDir, "00001-current.nb").writeText("legacy chapter")
        File(bookDir, "00001-current.nr").writeText("")

        val selected = BookCacheSnapshot.resolveText(File(bookDir, "."), "00001-current.nb")

        assertEquals("legacy chapter", selected!!.file.readText())
        assertTrue(selected.nrPresent)
    }

    @Test
    fun `reader accepts managed fallback through a book directory alias`() {
        ManagedChapterCache.publish(bookDir, ManagedChapterCache.Kind.TEXT, "00001-current.nb", source)

        val selected = BookCacheSnapshot.resolveText(File(bookDir, "."), "00001-current.nb")

        assertEquals("managed chapter", selected!!.file.readText())
    }

    @Test
    fun `capture accepts directory aliases for legacy images too`() {
        bookDir.mkdirs()
        File(bookDir, "images/nested/picture.jpg").apply {
            parentFile!!.mkdirs()
            writeText("legacy image")
        }

        val snapshot = BookCacheSnapshot.capture(File(bookDir, "."))

        assertEquals("legacy image".toByteArray().size.toLong(), snapshot.size)
    }

    @Test
    fun `restore maps nr with nb and revokes older managed generation`() {
        val backup = File(root, "restore-source").apply { mkdirs() }
        File(backup, "00001-old.nb").writeText("restored")
        File(backup, "00001-old.nr").writeText("")
        File(backup, "images/nested/picture.jpg").apply { parentFile!!.mkdirs(); writeText("picture") }
        val chapter = BookChapter(url = "chapter", title = "current", bookUrl = "book", index = 1).apply { titleMD5 = "current" }
        ManagedChapterCache.publish(bookDir, ManagedChapterCache.Kind.TEXT, chapter.getFileName(), source)
        val generation = ManagedChapterCache.generation(bookDir)
        val count = Restore.restoreBookCacheFiles(backup, bookDir, listOf(ChapterCacheInfo(1, "old", "old", "00001-old.nb")), listOf(chapter))
        assertEquals(1, count)
        assertEquals("restored", File(bookDir, chapter.getFileName()).readText())
        assertTrue(File(bookDir, chapter.getFileName("nr")).isFile)
        assertEquals("picture", File(bookDir, "images/nested/picture.jpg").readText())
        assertTrue(ManagedChapterCache.read(bookDir, ManagedChapterCache.Kind.TEXT, chapter.getFileName()) == null)
        assertTrue(ManagedChapterCache.publish(bookDir, ManagedChapterCache.Kind.TEXT, chapter.getFileName(), source, expectedGeneration = generation) == null)
        File(backup, "00001-old.nr").delete()
        Restore.restoreBookCacheFiles(backup, bookDir, listOf(ChapterCacheInfo(1, "old", "old", "00001-old.nb")), listOf(chapter))
        assertFalse(File(bookDir, chapter.getFileName("nr")).exists())
    }
}
