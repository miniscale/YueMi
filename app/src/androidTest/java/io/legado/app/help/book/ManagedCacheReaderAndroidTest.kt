package io.legado.app.help.book

import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.storage.Restore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** 真实缓存根上的生产迁移、读取、枚举、二次换源与删除；仅创建随机身份的章节和专属目录。 */
@RunWith(AndroidJUnit4::class)
class ManagedCacheReaderAndroidTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun productionReaderManifestSecondSourceExportAndDeleteAgree() {
        val prefix = "managed-reader-${System.nanoTime()}"
        val books = (0..3).map { index ->
            Book(bookUrl = "https://cache-probe.invalid/$prefix/$index",
                origin = "https://cache-probe.invalid/source", name = "$prefix-$index",
                author = "隔离验收", totalChapterNum = 1, canUpdate = false)
        }
        val chapters = books.mapIndexed { index, book ->
            BookChapter(bookUrl = book.bookUrl, url = "${book.bookUrl}/chapter", index = index,
                title = "第1章 风起")
        }.toMutableList()
        val dirs = books.map(BookHelp::getCacheDir)
        val owned = arrayListOf<File>()
        val inserted = arrayListOf<String>()
        val exportDir = File(instrumentation.targetContext.cacheDir, "$prefix-export")
        var primary: Throwable? = null
        try {
            assertTrue("实际缓存根不可用", File(BookHelp.cachePath).isDirectory)
            chapters.forEach { chapter ->
                assertTrue(appDb.bookChapterDao.getChapterList(chapter.bookUrl).isEmpty())
                assertEquals(null, appDb.bookDao.getBook(chapter.bookUrl))
            }
            inserted.addAll(books.map { it.bookUrl })
            appDb.bookDao.insert(*books.toTypedArray())
            appDb.bookChapterDao.insert(*chapters.toTypedArray())
            // 先登记书籍再创建缓存，避免空目录被启动期的无效缓存清理当作孤儿。
            dirs.forEach { dir ->
                assertFalse("不能接管已有目录", dir.exists())
                assertTrue("无法取得专属目录", dir.mkdir())
                owned.add(dir)
                evidence("OWNED_ROOT=${dir.absolutePath}")
            }
            assertTrue(exportDir.mkdir())
            owned.add(exportDir)
            evidence("OWNED_ROOT=${exportDir.absolutePath}")
            val body = "离线正文\n图片与标题标记保持原值\n"
            val oldBody = File(dirs[0], chapters[0].getFileName()).apply { writeText(body) }
            val oldNr = File(dirs[0], chapters[0].getFileName("nr")).apply { writeText("1") }
            val imageUrl = "https://cache-probe.invalid/image.png"
            val oldImage = BookHelp.getImage(books[0], imageUrl)
            assertTrue(oldImage.parentFile!!.mkdirs() || oldImage.parentFile!!.isDirectory)
            oldImage.writeText("isolated-image-bytes")

            assertEquals(1, SourceChangeCacheMigrator.migrate(books[0], books[1],
                listOf(chapters[1]), SourceChangeCacheMigrator.MODE_INDEX))
            CacheManifestHelper.clearMemoryCache()
            assertEquals(body, BookHelp.getContent(books[1], chapters[1]))
            assertTrue(BookHelp.hasContent(books[1], chapters[1]))
            assertFalse(BookHelp.removeSameTitle(books[1], chapters[1]))
            assertTrue(BookHelp.getChapterFiles(books[1]).contains(chapters[1].getFileName()))
            assertFalse(File(dirs[1], chapters[1].getFileName()).exists())
            val manifest = CacheManifestHelper.read(books[1])
            assertNotNull(manifest)
            assertEquals(1, manifest!!.cachedIndexes.size)
            assertEquals("isolated-image-bytes", BookHelp.resolveImage(books[1], imageUrl)!!.readText())
            assertEquals(1, SourceChangeCacheMigrator.cachedChapters(books[1]).size)
            BookHelp.setRemoveSameTitle(books[1], chapters[1], true)
            assertTrue(BookHelp.removeSameTitle(books[1], chapters[1]))
            BookHelp.setRemoveSameTitle(books[1], chapters[1], false)
            assertFalse(BookHelp.removeSameTitle(books[1], chapters[1]))
            assertEquals(1, SourceChangeCacheMigrator.migrate(books[1], books[2],
                listOf(chapters[2]), SourceChangeCacheMigrator.MODE_INDEX))
            CacheManifestHelper.clearMemoryCache()
            assertEquals(body, BookHelp.getContent(books[2], chapters[2]))
            assertEquals(body, BookHelp.getContent(books[1], chapters[1]))
            assertEquals(body, oldBody.readText())
            assertEquals("1", oldNr.readText())
            assertEquals("isolated-image-bytes", oldImage.readText())

            // 托管 payload 不改名，目录与全文搜索仍必须拿到当前章节名及对应 nr 别名。
            val previousChapter = chapters[2]
            chapters[2] = previousChapter.copy(title = "第1章 目录改名")
            chapters[3] = chapters[3].copy(title = chapters[2].title)
            assertFalse(previousChapter.getFileName() == chapters[2].getFileName())
            ChapterCacheMigrator(dirs[2].absolutePath, listOf(previousChapter))
                .migrate(listOf(chapters[2]))
            appDb.bookChapterDao.insert(chapters[2], chapters[3])
            CacheManifestHelper.refresh(books[2], listOf(chapters[2]))
            assertEquals(body, BookHelp.getContent(books[2], chapters[2]))
            assertTrue(BookHelp.hasContent(books[2], chapters[2]))
            val renamedFiles = BookHelp.getChapterFiles(books[2])
            assertTrue(renamedFiles.contains(chapters[2].getFileName()))
            assertTrue(renamedFiles.contains(chapters[2].getFileName("nr")))
            assertFalse(File(dirs[2], chapters[2].getFileName()).exists())
            BookHelp.setRemoveSameTitle(books[2], chapters[2], true)
            assertTrue(BookHelp.removeSameTitle(books[2], chapters[2]))
            assertFalse(BookHelp.getChapterFiles(books[2]).contains(chapters[2].getFileName("nr")))
            BookHelp.setRemoveSameTitle(books[2], chapters[2], false)
            assertFalse(BookHelp.removeSameTitle(books[2], chapters[2]))
            assertTrue(BookHelp.getChapterFiles(books[2]).contains(chapters[2].getFileName("nr")))

            val exported = BookCacheSnapshot.materialize(dirs[2], exportDir,
                listOf(chapters[2]), CacheManifestHelper.read(books[2]))
            assertEquals(1, exported.chapters.size)
            assertEquals(body, File(exportDir, chapters[2].getFileName()).readText())
            assertTrue(File(exportDir, chapters[2].getFileName("nr")).isFile)
            assertFalse(File(exportDir, ManagedChapterCache.DIRECTORY_NAME).exists())
            assertEquals(1, Restore.restoreBookCacheFiles(exportDir, dirs[3],
                exported.chapters, listOf(chapters[3])))
            CacheManifestHelper.clearMemoryCache()
            assertEquals(body, BookHelp.getContent(books[3], chapters[3]))
            assertFalse(BookHelp.removeSameTitle(books[3], chapters[3]))
            assertEquals("isolated-image-bytes", BookHelp.resolveImage(books[3], imageUrl)!!.readText())
            assertFalse(File(dirs[3], ManagedChapterCache.DIRECTORY_NAME).exists())

            // 普通下载路径仍优先，之后显式删章也必须删除被遮住的旧托管回退。
            BookHelp.saveText(books[1], chapters[1], "新下载正文")
            assertEquals("新下载正文", BookHelp.getContent(books[1], chapters[1]))
            BookHelp.delContent(books[1], chapters[1])
            CacheManifestHelper.clearMemoryCache()
            assertEquals(null, BookHelp.getContent(books[1], chapters[1]))
            assertFalse(BookHelp.hasContent(books[1], chapters[1]))
            BookHelp.clearCache(books[2])
            assertFalse(dirs[2].exists())
            assertEquals(body, oldBody.readText())
            evidence("PRODUCTION_READER_SECOND_SOURCE_EXPORT_DELETE_PASSED")
        } catch (error: Throwable) {
            primary = error
            throw error
        } finally {
            var cleanup: Throwable? = null
            fun attempt(block: () -> Unit) {
                runCatching(block).exceptionOrNull()?.let { error ->
                    if (cleanup == null) cleanup = error else cleanup!!.addSuppressed(error)
                }
            }
            inserted.forEach { url ->
                attempt {
                    appDb.bookDao.delete(books.first { it.bookUrl == url })
                    assertEquals(null, appDb.bookDao.getBook(url))
                    assertTrue(appDb.bookChapterDao.getChapterList(url).isEmpty())
                }
            }
            owned.forEach { dir ->
                attempt {
                    ManagedChapterCache.deleteBook(dir)
                    CacheManifestHelper.invalidateCacheDir(dir)
                    assertFalse("专属目录未清理", dir.exists())
                    evidence("CLEANED_ROOT=${dir.absolutePath}")
                }
            }
            cleanup?.let { error ->
                if (primary != null) primary.addSuppressed(error) else throw error
            }
        }
    }

    private fun evidence(message: String) {
        instrumentation.sendStatus(0, Bundle().apply { putString("managedReaderEvidence", message) })
    }
}
