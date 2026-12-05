package io.legado.app.help.book

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import java.time.LocalDate
import android.content.Context
import splitties.init.appCtx
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** 使用真实完成态验证清单、逻辑名称及连续目录刷新的边界。 */
class CacheManifestManagedTest {
    @get:Rule val temp = TemporaryFolder()
    private val book = Book(bookUrl = "book-url", name = "书名")
    private val old = BookChapter(bookUrl = "book-url", url = "chapter-url", index = 1, title = "旧标题")
    private lateinit var dir: File

    @Before fun setUp() {
        dir = temp.newFolder("cache")
        // BookHelp 初始化会捕获 appCtx.externalFiles，必须先提供 JVM 的目录边界。
        val context = mockk<Context>(relaxed = true)
        mockkStatic("splitties.init.AppCtxKt")
        every { appCtx } returns context
        every { context.getExternalFilesDir(any()) } returns dir
        every { context.filesDir } returns dir
        mockkObject(BookHelp)
        every { BookHelp.getCacheDir(any()) } returns dir
        CacheManifestHelper.clearMemoryCache()
    }

    @After fun tearDown() {
        unmockkObject(BookHelp)
        unmockkStatic("splitties.init.AppCtxKt")
        CacheManifestHelper.clearMemoryCache()
    }

    private fun publish(chapter: BookChapter = old): ManagedChapterCache.Entry {
        val source = temp.newFile().apply { writeText("托管正文") }
        return ManagedChapterCache.publish(dir, ManagedChapterCache.Kind.TEXT, chapter.getFileName(), source,
            ManagedChapterCache.Metadata(chapter.url, chapter.index, chapter.title, Book.Converters.readConfigGson.toJson(book)))!!
    }

    @Test fun `metadata book JSON retains nullable and populated reading dates`() {
        val codec = Book.Converters.readConfigGson
        assertNull(codec.fromJson(codec.toJson(book), Book::class.java).readConfig)
        val dated = book.copy(readConfig = Book.ReadConfig(
            startDate = LocalDate.of(2026, 12, 5), dailyChapters = 7))
        val body = temp.newFile().apply { writeText("带日期的缓存元数据") }
        val entry = ManagedChapterCache.publish(dir, ManagedChapterCache.Kind.TEXT,
            old.getFileName(), body, ManagedChapterCache.Metadata(
                old.url, old.index, old.title, codec.toJson(dated)))!!
        val decoded = codec.fromJson(entry.metadata.bookJson, Book::class.java)
        assertEquals(dated.readConfig, decoded.readConfig)
        val rebuilt = CacheManifestHelper.read(File(dir, CacheManifestHelper.MANIFEST_FILE_NAME))!!
        assertEquals(book.bookUrl, rebuilt.bookUrl)
        assertEquals(1, rebuilt.cachedChapterCount)
        assertEquals(entry.file, CacheManifestHelper.cachedTextFile(book, old, rebuilt))
    }

    @Test fun `managed resolves by URL while logical name follows refreshed chapter`() {
        val entry = publish()
        val updated = old.copy(index = 8, title = "新标题")
        assertEquals(updated.getFileName(), CacheManifestHelper.cachedTextFileName(book, updated))
        assertEquals(entry.file, CacheManifestHelper.cachedTextFile(book, updated))
        assertNull(CacheManifestHelper.legacyCachedTextFileName(book, updated))
    }

    @Test fun `empty and directory traditional current block managed fallback`() {
        val entry = publish()
        val target = File(dir, old.getFileName())
        target.writeText("")
        assertEquals(target, CacheManifestHelper.cachedTextFile(book, old))
        target.delete()
        target.mkdir()
        assertEquals(target, CacheManifestHelper.cachedTextFile(book, old))
        assertEquals("托管正文", entry.file.readText())
    }

    @Test fun `traditional historical body wins over managed current`() {
        val current = old.copy(index = 2, title = "新标题")
        publish(current)
        val legacy = File(dir, old.getFileName()).apply { writeText("传统正文") }
        val manifest = CacheBookManifest(chapters = listOf(CacheChapterManifest(
            index = old.index, title = old.title, url = old.url, cached = true)))
        assertEquals(legacy, CacheManifestHelper.cachedTextFile(book, current, manifest))
    }

    @Test fun `only committed metadata reconstructs missing manifest in memory`() {
        val entry = publish()
        val file = File(dir, CacheManifestHelper.MANIFEST_FILE_NAME)
        val restored = CacheManifestHelper.read(file)!!
        assertEquals(book.bookUrl, restored.bookUrl)
        assertEquals(1, restored.cachedChapterCount)
        assertFalse(file.exists())
        File(entry.file.parentFile, "commit").delete()
        assertNull(CacheManifestHelper.read(file))
    }

    @Test fun `refresh counts managed chapter and never renames immutable payload`() {
        val entry = publish()
        val updated = old.copy(index = 3, title = "中间标题")
        val final = old.copy(index = 9, title = "最终标题")
        val migrator = ChapterCacheMigrator(dir.path, listOf(old))
        migrator.migrate(listOf(updated))
        migrator.migrate(listOf(final))
        assertEquals(1, CacheManifestHelper.refresh(book, listOf(final))!!.cachedChapterCount)
        assertEquals(entry.file, CacheManifestHelper.cachedTextFile(book, final))
        assertFalse(File(dir, final.getFileName()).exists())
        assertEquals(entry, ManagedChapterCache.read(dir, ManagedChapterCache.Kind.TEXT, entry.logicalName))
    }

    @Test fun `stale refresh ticket cannot recreate deleted book`() {
        publish()
        val generation = ManagedChapterCache.generation(dir)
        ManagedChapterCache.deleteBook(dir)
        assertNull(CacheManifestHelper.refresh(book, listOf(old), generation))
        assertFalse(dir.exists())
    }

    @Test fun `refresh callback cannot recreate manifest after deletion`() {
        publish()
        val result = CacheManifestHelper.write(book, listOf(old)) {
            ManagedChapterCache.deleteBook(dir)
            true
        }
        assertNull(result)
        assertFalse(dir.exists())
    }
}
