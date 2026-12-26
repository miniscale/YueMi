package io.legado.app.help.storage

import io.legado.app.data.entities.BookChapter
import io.legado.app.help.book.CacheManifestHelper
import io.legado.app.help.book.ManagedChapterCache
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** 恢复失败不能损坏原来的正文、标记、图片或托管完成记录。 */
class BookCacheRestoreTest {
    private val root = Files.createTempDirectory("book-cache-restore").toFile()
    private val backup = root.resolve("backup").apply { mkdir() }
    private val book = root.resolve("book").apply { mkdir() }
    private val body = backup.resolve("chapter.nb").apply { writeText("new body") }
    private val marker = backup.resolve("chapter.nr").apply { writeText("new marker") }

    @After
    fun tearDown() {
        ManagedChapterCache.clearAll(root)
    }

    private fun restore() = Restore.restoreBookCacheFiles(backup, book, emptyList(), emptyList())

    private fun snapshot() = book.walkTopDown().associate {
        it.relativeTo(book).path to if (it.isFile) it.readBytes().toList() else null
    }

    @Test
    fun `conflicting marker directory preserves old body and managed state`() {
        ManagedChapterCache.publish(book, ManagedChapterCache.Kind.TEXT, body.name, body)
        book.resolve(body.name).writeText("old body")
        book.resolve(marker.name).apply { mkdir() }.resolve("keep").writeText("unrelated")
        val before = snapshot()

        assertThrows(IOException::class.java) { restore() }

        assertEquals(before, snapshot())
    }

    @Test
    fun `short image copy discards staging without revoking or changing original files`() {
        val image = book.resolve("images/cover.jpg").apply { parentFile!!.mkdirs(); writeText("old image") }
        val target = book.resolve(body.name).apply { writeText("old body") }
        val original = snapshot()
        val generation = ManagedChapterCache.generation(book)
        // 模拟输入提前结束：磁盘上实际可读的字节少于初始报告长度。
        val truncated = object : File(body.path) {
            override fun length() = super.length() + 1L
        }

        assertThrows(IOException::class.java) {
            restoreCacheBatch(book) { batch ->
                batch.stage(body, target)
                batch.stage(truncated, image)
            }
        }

        assertEquals(original, snapshot())
        assertEquals(generation, ManagedChapterCache.generation(book))
    }

    @Test
    fun `publication failure rolls back installed files and restores displaced managed entry`() {
        val entry = ManagedChapterCache.publish(book, ManagedChapterCache.Kind.TEXT, body.name, body)!!
        val target = book.resolve(body.name).apply { writeText("old body") }
        val targetNr = book.resolve(marker.name).apply { writeText("old marker") }
        val before = snapshot()
        val failure = IOException("marker publication failed")

        val error = assertThrows(IOException::class.java) {
            ManagedChapterCache.withLock {
                BookCacheRestoreBatch().use { batch ->
                    batch.retireManaged(book, ManagedChapterCache.Kind.TEXT, body.name)
                    batch.stage(body, target)
                    batch.stage(marker, targetNr)
                    batch.commit { staged, destination ->
                        if (destination == targetNr) {
                            assertEquals("new body", target.readText())
                            assertFalse(entry.file.exists())
                            throw failure
                        }
                        Files.move(staged.toPath(), destination.toPath())
                    }
                }
            }
        }

        assertSame(failure, error)
        assertEquals(before, snapshot())
    }

    @Test
    fun `rollback conflict preserves both unexpected image and displaced original`() {
        val target = book.resolve("cover.jpg").apply { writeText("old image") }
        val error = assertThrows(IOException::class.java) {
            ManagedChapterCache.withLock {
                BookCacheRestoreBatch().use { batch ->
                    batch.stage(body, target)
                    batch.commit { staged, destination ->
                        assertEquals(destination.parentFile, staged.parentFile)
                        destination.writeText("concurrent image")
                        throw IOException("publication failed")
                    }
                }
            }
        }

        assertEquals("publication failed", error.message)
        assertTrue(error.suppressed.isNotEmpty())
        assertEquals("concurrent image", target.readText())
        assertEquals("old image", book.listFiles()!!.single { it != target }.readText())
    }

    @Test
    fun `successful restore replaces managed and nested images without leftover files`() {
        val top = "images/cover.jpg"
        val nested = "images/nested/cover.jpg"
        ManagedChapterCache.publish(book, ManagedChapterCache.Kind.IMAGE, "cover.jpg", body)
        listOf(top, nested).forEach { name ->
            backup.resolve(name).apply { parentFile!!.mkdirs(); writeText("new $name") }
            book.resolve(name).apply { parentFile!!.mkdirs(); writeText("old $name") }
        }

        assertEquals(1, restore())

        assertEquals("new $top", book.resolve(top).readText())
        assertEquals("new $nested", book.resolve(nested).readText())
        assertNull(ManagedChapterCache.read(book, ManagedChapterCache.Kind.IMAGE, "cover.jpg"))
        assertFalse(book.walkTopDown().any { it.name.startsWith(".restore-") })
    }

    @Test
    fun `last mapped body determines marker and retires managed aliases by url`() {
        val chapter = BookChapter(url = "chapter", title = "current", bookUrl = "book", index = 1)
            .apply { titleMD5 = "current" }
        val alias = "historical.nb"
        ManagedChapterCache.publish(
            book, ManagedChapterCache.Kind.TEXT, alias, body,
            ManagedChapterCache.Metadata(chapterUrl = chapter.url), nrPresent = true,
        )
        val last = backup.resolve("last.nb").apply { writeText("last body") }
        val infos = listOf(body, last).map { ChapterCacheInfo(1, "old", "old", it.name) }

        Restore.restoreBookCacheFiles(backup, book, infos, listOf(chapter))

        assertEquals("last body", book.resolve(chapter.getFileName()).readText())
        assertFalse(book.resolve(chapter.getFileName("nr")).exists())
        assertNull(ManagedChapterCache.read(book, ManagedChapterCache.Kind.TEXT, alias))
    }

    @Test
    fun `publisher queued during staging cannot republish with a stale ticket`() {
        val ticket = ManagedChapterCache.generation(book)
        val started = CountDownLatch(1)
        val publish = FutureTask {
            started.countDown()
            ManagedChapterCache.publish(
                book, ManagedChapterCache.Kind.TEXT, "stale.nb", body,
                expectedGeneration = ticket,
            )
        }

        restoreCacheBatch(book) { batch ->
            batch.stage(body, book.resolve(body.name))
            thread(isDaemon = true) { publish.run() }
            assertTrue(started.await(5, TimeUnit.SECONDS))
        }

        assertNull(publish.get(5, TimeUnit.SECONDS))
        assertEquals("new body", book.resolve(body.name).readText())
        assertTrue(ManagedChapterCache.entries(book).isEmpty())
    }

    @Test
    fun `image conflict does not delete the target directory or managed image`() {
        val image = backup.resolve("images/cover.jpg").apply { parentFile!!.mkdirs(); writeText("new image") }
        ManagedChapterCache.publish(book, ManagedChapterCache.Kind.IMAGE, image.name, body)
        book.resolve("images/cover.jpg").apply { mkdirs() }.resolve("keep").writeText("unrelated")
        val before = snapshot()

        assertThrows(IOException::class.java) { restore() }

        assertEquals(before, snapshot())
    }

    @Test
    fun `nested image failure leaves original chapter marker and manifest intact`() {
        backup.resolve("images/nested/picture.jpg").apply { parentFile!!.mkdirs(); writeText("new image") }
        book.resolve("images/nested").apply { parentFile!!.mkdirs(); writeText("not a directory") }
        ManagedChapterCache.publish(book, ManagedChapterCache.Kind.TEXT, body.name, body)
        book.resolve(body.name).writeText("old body")
        book.resolve(marker.name).writeText("old marker")
        book.resolve(CacheManifestHelper.MANIFEST_FILE_NAME).writeText("{}")
        val before = snapshot()

        assertThrows(IOException::class.java) { restore() }

        assertEquals(before, snapshot())
    }
}
