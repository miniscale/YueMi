package io.legado.app.help.book

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** 完成态、冲突、生命周期与导出描述符的真实文件回归，不替换发布器。 */
class ManagedChapterCacheTest {
    private val root = Files.createTempDirectory("managed_chapter").toFile()
    private val book = File(root, "book")
    private val source = File(root, "source").apply { writeText("原缓存正文") }
    private val text = ManagedChapterCache.Kind.TEXT
    private val metadata = ManagedChapterCache.Metadata("chapter-url", 7, "旧标题", "book-json")

    @After
    fun tearDown() {
        ManagedChapterCache.clearAll(root)
    }

    private fun publish(name: String = "7-title.nb") = ManagedChapterCache.publish(
        book, text, name, source, metadata, nrPresent = true,
    )!!

    @Test
    fun `published descriptor preserves source and never creates traditional target`() {
        val entry = publish()
        assertEquals("原缓存正文", entry.file.readText())
        assertEquals(metadata, entry.metadata)
        assertEquals("原缓存正文", source.readText())
        assertFalse(File(book, "7-title.nb").exists())
        assertFalse(File(book, "7-title.nr").exists())
        assertEquals(entry, ManagedChapterCache.read(book, text, entry.logicalName))
        assertEquals(listOf(entry), ManagedChapterCache.entries(book))
    }

    @Test
    fun `traditional nonempty empty and directory targets all block publication`() {
        listOf("body", "empty", "directory").forEach { kind ->
            val name = "$kind.nb"
            val target = File(book, name).apply { parentFile!!.mkdirs() }
            if (kind == "directory") target.mkdir() else target.writeText(if (kind == "empty") "" else "已有正文")
            val before = tree(book)
            assertNull(ManagedChapterCache.publish(book, text, name, source))
            assertEquals(before, tree(book))
        }
    }

    @Test
    fun `existing reservation objects are neither claimed nor cleaned`() {
        listOf("nonempty", "empty", "file").forEach { kind ->
            val name = "$kind.nb"
            val reservation = ManagedChapterCache.entryDirectory(book, text, name)
            reservation.parentFile!!.mkdirs()
            if (kind == "file") reservation.writeText("sentinel") else {
                reservation.mkdir()
                if (kind == "nonempty") File(reservation, "sentinel").writeText("keep")
            }
            val before = tree(book)
            assertNull(ManagedChapterCache.publish(book, text, name, source))
            assertEquals(before, tree(book))
            assertNull(ManagedChapterCache.read(book, text, name))
        }
    }

    @Test
    fun `partial full uncommitted corrupted and wrong token entries never enumerate`() {
        val entry = publish()
        val owner = entry.file.parentFile!!
        val commit = File(owner, "commit")
        assertTrue(commit.delete())
        entry.file.writeText("一半")
        assertNull(ManagedChapterCache.read(book, text, entry.logicalName))
        entry.file.writeText(source.readText())
        assertNull(ManagedChapterCache.read(book, text, entry.logicalName))
        assertTrue(commit.mkdir())
        assertNotNull(ManagedChapterCache.read(book, text, entry.logicalName))
        val changedBytes = source.readBytes().also { it[0] = (it[0].toInt() xor 1).toByte() }
        entry.file.writeBytes(changedBytes)
        assertNull(ManagedChapterCache.read(book, text, entry.logicalName))
        assertTrue(ManagedChapterCache.entries(book).isEmpty())
        entry.file.writeText(source.readText())
        val record = File(owner, "record")
        val bytes = record.readBytes()
        record.writeBytes(bytes.copyOf(bytes.size - 1))
        assertNull(ManagedChapterCache.read(book, text, entry.logicalName))
        record.writeBytes(bytes)
        val other = File(owner.parentFile, "other-owner").apply { mkdir() }
        assertNull(ManagedChapterCache.read(book, text, entry.logicalName))
        assertTrue(other.delete())
        assertNotNull(ManagedChapterCache.read(book, text, entry.logicalName))
    }

    @Test
    fun `payload from another key fails record key verification`() {
        val first = publish("first.nb")
        val second = publish("second.nb")
        File(second.file.parentFile, "record").writeBytes(File(first.file.parentFile, "record").readBytes())
        assertNull(ManagedChapterCache.read(book, text, "second.nb"))
        assertEquals(listOf("first.nb"), ManagedChapterCache.entries(book).map { it.logicalName })
    }

    @Test
    fun `two production publishers return exactly one immutable winner`() {
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val done = CountDownLatch(2)
        val results = arrayOfNulls<ManagedChapterCache.Entry>(2)
        val errors = arrayOfNulls<Throwable>(2)
        val workers = (0..1).map { index ->
            thread(isDaemon = true, name = "managed-publisher-$index") {
                try {
                    ready.countDown()
                    check(start.await(5, TimeUnit.SECONDS))
                    results[index] = ManagedChapterCache.publish(book, text, "race.nb", source)
                } catch (error: Throwable) {
                    errors[index] = error
                } finally {
                    done.countDown()
                }
            }
        }
        try {
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            start.countDown()
            assertTrue(done.await(5, TimeUnit.SECONDS))
        } finally {
            start.countDown()
            workers.forEach { it.join(5000) }
        }
        assertTrue(workers.none { it.isAlive })
        assertTrue(errors.all { it == null })
        assertEquals(1, results.count { it != null })
        assertEquals(results.filterNotNull().single(), ManagedChapterCache.read(book, text, "race.nb"))
    }

    @Test
    fun `delete invalidates captured generation before stale publisher can resurrect`() {
        publish()
        val generation = ManagedChapterCache.generation(book)
        ManagedChapterCache.deleteChapter(book, setOf("7-title.nb"), metadata.chapterUrl)
        assertNull(ManagedChapterCache.publish(book, text, "new.nb", source, expectedGeneration = generation))
        assertNull(ManagedChapterCache.read(book, text, "7-title.nb"))
        ManagedChapterCache.deleteBook(book)
        assertFalse(book.exists())
        assertNull(ManagedChapterCache.publish(book, text, "new.nb", source, expectedGeneration = generation))
        assertFalse(book.exists())
    }

    @Test
    fun `clear all invalidates ticket even for previously missing book`() {
        val generation = ManagedChapterCache.generation(book)
        ManagedChapterCache.clearAll(root)
        assertNull(ManagedChapterCache.publish(book, text, "new.nb", source, expectedGeneration = generation))
        assertFalse(root.exists())
    }

    @Test
    fun `historical URL resolution deletion and explicit nr toggles agree`() {
        val entry = publish()
        assertEquals(entry, ManagedChapterCache.findText(book, "8-new.nb", metadata.chapterUrl))
        ManagedChapterCache.setRemoveSameTitle(book, "8-new.nb", true, metadata.chapterUrl)
        assertFalse(ManagedChapterCache.read(book, text, entry.logicalName)!!.nrPresent)
        ManagedChapterCache.setRemoveSameTitle(book, "8-new.nb", false, metadata.chapterUrl)
        assertTrue(ManagedChapterCache.read(book, text, entry.logicalName)!!.nrPresent)
        val native = File(book, "8-new.nb").apply { writeText("新下载正文") }
        ManagedChapterCache.deleteChapter(book, setOf(native.name), metadata.chapterUrl)
        assertFalse(native.exists())
        assertTrue(ManagedChapterCache.entries(book).isEmpty())
    }

    @Test
    fun `record failure after copy cleans only owned reservation and preserves primary exception`() {
        val kept = publish()
        try {
            ManagedChapterCache.publish(
                book, text, "fail.nb", source,
                metadata.copy(bookJson = "x".repeat(1024 * 1024 + 1)),
            )
            throw AssertionError("应传播记录过大")
        } catch (error: IOException) {
            assertEquals("缓存记录字段过大", error.message)
            assertFalse(ManagedChapterCache.entryDirectory(book, text, "fail.nb").exists())
            assertEquals(listOf(kept), ManagedChapterCache.entries(book))
        }
    }

    @Test
    fun `uncommitted nr override preserves last committed value and write errors propagate`() {
        val entry = publish()
        ManagedChapterCache.setRemoveSameTitle(book, entry.logicalName, true)
        val overrides = File(entry.file.parentFile, "nr-overrides")
        File(overrides, "2").apply { mkdir() }.resolve("value").writeText("1")
        assertFalse(ManagedChapterCache.read(book, text, entry.logicalName)!!.nrPresent)
        assertTrue(overrides.deleteRecursively())
        overrides.writeText("blocked")
        try {
            ManagedChapterCache.setRemoveSameTitle(book, entry.logicalName, false)
            throw AssertionError("应传播开关目录写入失败")
        } catch (_: IOException) {
            assertEquals("blocked", overrides.readText())
            assertEquals("原缓存正文", entry.file.readText())
        }
    }

    @Test
    fun `images preserve existing files and reject invalid parents and nr conflicts`() {
        val imageKind = ManagedChapterCache.Kind.IMAGE
        val native = File(book, "images/a.jpg").apply { parentFile!!.mkdirs(); writeText("old-image") }
        assertNull(ManagedChapterCache.publish(book, imageKind, native.name, source))
        assertEquals("old-image", native.readText())
        assertNotNull(ManagedChapterCache.publish(book, imageKind, "b.jpg", source))
        val imageDirectory = File(book, "images/directory.jpg").apply { mkdir() }
        try {
            ManagedChapterCache.publish(book, imageKind, imageDirectory.name, source)
            throw AssertionError("不应忽略已有图片目录")
        } catch (_: IOException) {
            assertTrue(imageDirectory.isDirectory)
        }
        File(book, "bad.nr").mkdir()
        try {
            ManagedChapterCache.publish(book, text, "bad.nb", source, nrPresent = true)
            throw AssertionError("不应忽略已有 nr 目录")
        } catch (_: IOException) {
            assertTrue(File(book, "bad.nr").isDirectory)
        }
    }

    @Test
    fun `ticket cannot publish to another book and existing nr priority remains overridable`() {
        val foreign = File(root, "foreign")
        val ticket = ManagedChapterCache.generation(foreign)
        assertNull(ManagedChapterCache.publish(book, text, "new.nb", source, expectedGeneration = ticket))
        assertFalse(book.exists())
        val nr = File(book, "new.nr").apply { parentFile!!.mkdirs(); writeText("") }
        val entry = ManagedChapterCache.publish(book, text, "new.nb", source)!!
        assertTrue(entry.nrPresent)
        ManagedChapterCache.setRemoveSameTitle(book, entry.logicalName, true)
        assertFalse(ManagedChapterCache.read(book, text, entry.logicalName)!!.nrPresent)
        assertTrue(nr.exists())
    }

    @Test
    fun `invalid completion marker and unknown record version remain invisible`() {
        val entry = publish()
        val owner = entry.file.parentFile!!
        val commit = File(owner, "commit")
        File(commit, "not-empty").writeText("x")
        assertNull(ManagedChapterCache.read(book, text, entry.logicalName))
        assertTrue(File(commit, "not-empty").delete())
        val record = File(owner, "record")
        val bytes = record.readBytes()
        record.writeBytes(bytes.copyOf().also { it[7] = 99 })
        assertNull(ManagedChapterCache.read(book, text, entry.logicalName))
        record.writeBytes(bytes)
        assertNotNull(ManagedChapterCache.read(book, text, entry.logicalName))
    }

    @Test
    fun `logical key rejects traversal before any filesystem write`() {
        listOf("../escape.nb", "a/b.nb", "a\\b.nb", "/root.nb", "..").forEach { name ->
            try {
                ManagedChapterCache.publish(book, text, name, source)
                throw AssertionError("应拒绝 $name")
            } catch (_: IllegalArgumentException) {
                assertFalse(book.exists())
            }
        }
    }

    private fun tree(dir: File): Map<String, String> = if (!dir.exists()) emptyMap() else {
        dir.walkTopDown().associate { file ->
            file.relativeTo(dir).path to if (file.isDirectory) "DIR" else file.readBytes().joinToString(",")
        }
    }
}
