package io.legado.app.help.book

import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.Book
import android.content.Context
import splitties.init.appCtx
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.unmockkObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

/**
 * [SourceChangeCacheMigrator] 的配对与改名部分。
 *
 * 重点是"跨书源配对不能串章"：按标题迁移时名字对不上、序号相同但标题完全不同的章节必须不迁；
 * 按序号迁移则只看顺序，标题不同也照搬。
 */
class SourceChangeCacheMigratorTest {

    private val cacheRoot: File = Files.createTempDirectory("cache_migrate").toFile()

    @After
    fun tearDown() {
        cacheRoot.deleteRecursively()
    }

    private fun chapter(
        index: Int,
        title: String,
        bookUrl: String,
        isVolume: Boolean = false,
    ) = BookChapter(
        url = "url-$bookUrl-$index",
        title = title,
        index = index,
        bookUrl = bookUrl,
        isVolume = isVolume,
    )

    /** 按旧书格式把正文落到旧目录，返回迁移器需要的"已缓存章节"（序号按非分卷章节的位置给） */
    private fun cached(
        dir: File,
        chapters: List<BookChapter>,
    ): List<SourceChangeCacheMigrator.CachedChapter> = chapters.mapIndexed { realIndex, chapter ->
        File(dir, chapter.getFileName()).writeText("正文:${chapter.title}")
        SourceChangeCacheMigrator.CachedChapter(chapter, realIndex, chapter.getFileName())
    }

    private fun migrateFiles(
        oldDir: File,
        newDir: File,
        cachedChapters: List<SourceChangeCacheMigrator.CachedChapter>,
        newChapters: List<BookChapter>,
        mode: Int,
        oldChapterCount: Int = (cachedChapters.maxOfOrNull { it.realIndex } ?: -1) + 1,
        beforePublish: ((File, File) -> Unit)? = null,
    ): Int = SourceChangeCacheMigrator.migrateFiles(
        oldDir, newDir, cachedChapters, newChapters, mode, oldChapterCount, beforePublish,
    )

    private fun published(dir: File, chapter: BookChapter): File =
        ManagedChapterCache.read(dir, ManagedChapterCache.Kind.TEXT, chapter.getFileName())!!.file

    @Test
    fun `source change entry points leave cache policy to the chapter migrator`() {
        // 只测迁移器无法发现调用方随后又挪走整目录；同源刷新仍可改名，检查限于 changeTo。
        val uiPath = "src/main/java/io/legado/app/ui/book"
        val root = listOf(File(uiPath), File("app", uiPath)).first { it.isDirectory }
        listOf(
            "read/ReadBookViewModel.kt",
            "manga/ReadMangaViewModel.kt",
            "info/BookInfoViewModel.kt",
            "audio/AudioPlayViewModel.kt",
        ).forEach { path ->
            val changeTo = File(root, path).readText()
                .substringAfter("fun changeTo(", "").substringBefore("\n    }")
            assertTrue(path, changeTo.contains("SourceChangeCacheMigrator.migrate("))
            assertFalse(path, changeTo.contains("updateCacheFolder("))
        }
    }

    @Test
    fun `nested chapter prefixes are normalized only once for similarity`() {
        assertEquals("第2章风起", ChapterTitleMatcher.pureName("第1章 第2章 风起"))
        assertEquals(0.4, ChapterTitleMatcher.similarity("第1章 第2章 风起", "第1章 风起"), 0.000001)
    }

    @Test
    fun `partial match preserves unmatched old text and shared images`() {
        val oldDir = File(cacheRoot, "old").apply { mkdirs() }
        val newDir = File(cacheRoot, "new")
        val oldChapters = listOf(chapter(0, "第1章 风起", "old"), chapter(1, "第2章 雨落", "old"))
        val cachedChapters = cached(oldDir, oldChapters)
        val image = File(oldDir, "images/shared.jpg").apply {
            parentFile!!.mkdirs()
            writeText("image")
        }
        val newChapter = chapter(0, "第一章 风起", "new")

        val count = migrateFiles(
            oldDir, newDir, cachedChapters, listOf(newChapter), SourceChangeCacheMigrator.MODE_TITLE,
        )

        assertEquals(1, count)
        assertEquals("正文:第1章 风起", published(newDir, newChapter).readText())
        assertEquals("正文:第2章 雨落", File(oldDir, oldChapters[1].getFileName()).readText())
        assertEquals("image", image.readText())
        assertEquals("image", ManagedChapterCache.read(newDir, ManagedChapterCache.Kind.IMAGE, "shared.jpg")!!.file.readText())
    }

    @Test
    fun `sparse cached duplicate normalized names respect distinct chapter nums`() {
        val oldDir = File(cacheRoot, "old").apply { mkdirs() }
        val newDir = File(cacheRoot, "new")
        val oldChapter = chapter(10, "第11章 风起", "old")
        val cachedChapters = cached(oldDir, listOf(oldChapter))
        val newFirst = chapter(0, "第1章 风起", "new")
        val newEleventh = chapter(10, "第11章 风起", "new")

        val count = migrateFiles(
            oldDir, newDir, cachedChapters, listOf(newFirst, newEleventh), SourceChangeCacheMigrator.MODE_TITLE,
        )

        assertEquals(1, count)
        assertFalse(File(newDir, newFirst.getFileName()).exists())
        assertEquals("正文:第11章 风起", published(newDir, newEleventh).readText())
    }

    @Test
    fun `title matching uses real index when new source has volume nodes`() {
        val oldDir = File(cacheRoot, "old").apply { mkdirs() }
        val newDir = File(cacheRoot, "new")
        val oldChapters = listOf(chapter(0, "风起", "old"), chapter(1, "风起", "old"))
        val cachedChapters = cached(oldDir, oldChapters)
        File(oldDir, oldChapters[0].getFileName()).writeText("first")
        File(oldDir, oldChapters[1].getFileName()).writeText("second")
        val newVolume = chapter(0, "第一卷", "new", isVolume = true)
        val newChapter = chapter(1, "风起", "new")

        val count = migrateFiles(
            oldDir,
            newDir,
            cachedChapters,
            listOf(newVolume, newChapter),
            SourceChangeCacheMigrator.MODE_TITLE,
        )

        assertEquals(1, count)
        // 新章节的原始 index 为 1，但去掉分卷后的真实位置是 0，应匹配旧缓存的第一章。
        assertEquals("first", published(newDir, newChapter).readText())
    }

    @Test
    fun `duplicate titles consume each cached file only once`() {
        val oldDir = File(cacheRoot, "old").apply { mkdirs() }
        val newDir = File(cacheRoot, "new")
        val oldChapters = listOf(chapter(0, "风起", "old"), chapter(10, "风起", "old"))
        val cachedChapters = cached(oldDir, oldChapters)
        File(oldDir, oldChapters[0].getFileName()).writeText("first")
        File(oldDir, oldChapters[1].getFileName()).writeText("second")
        val newChapters = listOf(chapter(0, "风起", "new"), chapter(1, "风起", "new"))

        val count = migrateFiles(
            oldDir, newDir, cachedChapters, newChapters, SourceChangeCacheMigrator.MODE_TITLE,
        )

        assertEquals(2, count)
        assertEquals("first", published(newDir, newChapters[0]).readText())
        assertEquals("second", published(newDir, newChapters[1]).readText())
    }

    @Test
    fun `shifted duplicate names do not mistake another old file for target cache`() {
        val oldDir = File(cacheRoot, "old").apply { mkdirs() }
        val newDir = File(cacheRoot, "new")
        val oldChapters = listOf(chapter(0, "风起", "old"), chapter(1, "风起", "old"))
        val cachedChapters = cached(oldDir, oldChapters)
        File(oldDir, oldChapters[0].getFileName()).writeText("first")
        File(oldDir, oldChapters[1].getFileName()).writeText("second")
        val newChapters = listOf(
            chapter(0, "卷一", "new", isVolume = true),
            chapter(1, "风起", "new"),
            chapter(2, "风起", "new"),
        )

        val count = migrateFiles(
            oldDir, newDir, cachedChapters, newChapters, SourceChangeCacheMigrator.MODE_INDEX,
        )

        assertEquals(2, count)
        assertEquals("first", published(newDir, newChapters[1]).readText())
        assertEquals("second", published(newDir, newChapters[2]).readText())
    }

    @Test
    fun `full old chapter count guides duplicate unnumbered title matching`() {
        val oldDir = File(cacheRoot, "old").apply { mkdirs() }
        val newDir = File(cacheRoot, "new")
        val oldCandidates = listOf(
            chapter(10, "风起", "old"),
            chapter(40, "风起", "old"),
        )
        val cachedChapters = oldCandidates.mapIndexed { index, chapter ->
            val realIndex = if (index == 0) 1 else 4
            File(oldDir, chapter.getFileName()).writeText("cached-$realIndex")
            SourceChangeCacheMigrator.CachedChapter(chapter, realIndex, chapter.getFileName())
        }
        val newChapters = listOf(
            chapter(0, "未缓存甲", "new"),
            chapter(1, "未缓存乙", "new"),
            chapter(2, "风起", "new"),
            chapter(3, "未缓存丙", "new"),
            chapter(4, "未缓存丁", "new"),
        )

        val count = migrateFiles(
            oldDir,
            newDir,
            cachedChapters,
            newChapters,
            SourceChangeCacheMigrator.MODE_TITLE,
            oldChapterCount = 10,
        )

        assertEquals(1, count)
        assertEquals("cached-4", published(newDir, newChapters[2]).readText())
    }

    @Test
    fun `failed marker copy publishes no body and retry succeeds`() {
        val oldDir = File(cacheRoot, "old").apply { mkdirs() }
        val newDir = File(cacheRoot, "new").apply { mkdirs() }
        val oldChapter = chapter(0, "第1章 风起", "old")
        val newChapter = chapter(0, "第1章 风起", "new")
        val cachedChapters = cached(oldDir, listOf(oldChapter))
        File(oldDir, oldChapter.getFileName().substringBeforeLast('.') + ".nr").writeText("1")
        // 同名目录阻止标记发布，但不妨碍正文路径写入，可验证标记必须先成功。
        val marker = File(newDir, newChapter.getFileName().substringBeforeLast('.') + ".nr")
        marker.mkdirs()

        val target = File(newDir, newChapter.getFileName())
        try {
            migrateFiles(
                oldDir,
                newDir,
                cachedChapters,
                listOf(newChapter),
                SourceChangeCacheMigrator.MODE_TITLE,
            )
            throw AssertionError("copy failure must be reported")
        } catch (_: java.io.IOException) {
            assertFalse(target.exists())
        }

        assertTrue(marker.delete())
        assertEquals(
            1,
            migrateFiles(
                oldDir,
                newDir,
                cachedChapters,
                listOf(newChapter),
                SourceChangeCacheMigrator.MODE_TITLE,
            ),
        )
        assertTrue(published(newDir, newChapter).isFile)
        assertTrue(ManagedChapterCache.read(newDir, ManagedChapterCache.Kind.TEXT, newChapter.getFileName())!!.nrPresent)
        assertTrue(File(oldDir, oldChapter.getFileName()).isFile)
    }

    @Test
    fun `image copy failure is reported without publishing body`() {
        val oldDir = File(cacheRoot, "old").apply { mkdirs() }
        val newDir = File(cacheRoot, "new").apply { mkdirs() }
        val oldChapter = chapter(0, "第1章 风起", "old")
        val newChapter = chapter(0, "第1章 风起", "new")
        val cachedChapters = cached(oldDir, listOf(oldChapter))
        val image = File(oldDir, "images/shared.jpg").apply {
            parentFile!!.mkdirs()
            writeText("image")
        }
        File(newDir, "images").writeText("blocks image directory")

        try {
            migrateFiles(
                oldDir, newDir, cachedChapters, listOf(newChapter), SourceChangeCacheMigrator.MODE_TITLE,
            )
            throw AssertionError("image copy failure must be reported")
        } catch (_: java.io.IOException) {
            assertFalse(File(newDir, newChapter.getFileName()).exists())
            assertEquals("image", image.readText())
            assertTrue(File(oldDir, oldChapter.getFileName()).isFile)
            assertFalse(newDir.listFiles().orEmpty().any { it.name.endsWith(".tmp") })
        }
    }

    @Test
    fun `repeated migration is idempotent and does not overwrite target`() {
        val oldDir = File(cacheRoot, "old").apply { mkdirs() }
        val newDir = File(cacheRoot, "new")
        val oldChapter = chapter(0, "第1章 风起", "old")
        val newChapter = chapter(0, "第1章 风起", "new")
        val cachedChapters = cached(oldDir, listOf(oldChapter))

        assertEquals(
            1,
            migrateFiles(
                oldDir, newDir, cachedChapters, listOf(newChapter), SourceChangeCacheMigrator.MODE_TITLE,
            ),
        )
        File(newDir, newChapter.getFileName()).writeText("newer cache")
        assertEquals(
            0,
            migrateFiles(
                oldDir, newDir, cachedChapters, listOf(newChapter), SourceChangeCacheMigrator.MODE_TITLE,
            ),
        )
        assertEquals("newer cache", File(newDir, newChapter.getFileName()).readText())
        assertTrue(File(oldDir, oldChapter.getFileName()).isFile)
    }

    @Test
    fun `concurrent publication keeps newly downloaded body`() {
        val oldDir = File(cacheRoot, "old").apply { mkdirs() }
        val newDir = File(cacheRoot, "new")
        val oldChapter = chapter(0, "第1章 风起", "old")
        val newChapter = chapter(0, "第1章 风起", "new")
        val cachedChapters = cached(oldDir, listOf(oldChapter))

        val count = migrateFiles(
            oldDir, newDir, cachedChapters, listOf(newChapter), SourceChangeCacheMigrator.MODE_TITLE,
            beforePublish = { _, target ->
                // 确定性复现：迁移检查之后，下载任务抢先写入目标。
                target.writeText("newer cache")
            },
        )

        assertEquals(0, count)
        assertEquals("newer cache", File(newDir, newChapter.getFileName()).readText())
        assertTrue(File(oldDir, oldChapter.getFileName()).isFile)
        assertFalse(newDir.listFiles().orEmpty().any { it.name.endsWith(".tmp") })
    }

    @Test
    fun `publication failure preserves source and exposes no committed body`() {
        val oldDir = File(cacheRoot, "old").apply { mkdirs() }
        val newDir = File(cacheRoot, "new")
        val oldChapter = chapter(0, "第1章 风起", "old")
        val newChapter = chapter(0, "第1章 风起", "new")
        val cachedChapters = cached(oldDir, listOf(oldChapter))
        val failure = IOException("injected publication failure")

        try {
            migrateFiles(
                oldDir, newDir, cachedChapters, listOf(newChapter), SourceChangeCacheMigrator.MODE_TITLE,
                beforePublish = { _, _ -> throw failure },
            )
            throw AssertionError("publication failure must be reported")
        } catch (exception: IOException) {
            assertTrue(exception === failure)
            assertFalse(File(newDir, newChapter.getFileName()).exists())
            assertTrue(File(oldDir, oldChapter.getFileName()).isFile)
            assertFalse(newDir.listFiles().orEmpty().any { it.name.endsWith(".tmp") })
        }
    }

    @Test
    fun `same normalized title copies cache and keeps old directory`() {
        val oldDir = File(cacheRoot, "old").apply { mkdirs() }
        val newDir = File(cacheRoot, "new")
        val oldChapter = chapter(0, "第1章 风起", "old")
        val newChapter = chapter(0, "第一章 风起", "new")

        val count = migrateFiles(
            oldDir,
            newDir,
            cached(oldDir, listOf(oldChapter)),
            listOf(newChapter),
            SourceChangeCacheMigrator.MODE_TITLE,
        )

        assertEquals(1, count)
        assertEquals("正文:第1章 风起", published(newDir, newChapter).readText())
        // 落库前保留旧源缓存，以便后续数据库提交失败时旧书仍可离线阅读。
        assertTrue(oldDir.isDirectory)
        assertTrue(File(oldDir, oldChapter.getFileName()).isFile)
    }

    @Test
    fun `identical chapter names count as migrated after safe copy`() {
        val oldDir = File(cacheRoot, "old").apply { mkdirs() }
        val newDir = File(cacheRoot, "new")
        val oldChapter = chapter(0, "第1章 风起", "old")

        val count = migrateFiles(
            oldDir,
            newDir,
            cached(oldDir, listOf(oldChapter)),
            listOf(chapter(0, "第1章 风起", "new")),
            SourceChangeCacheMigrator.MODE_TITLE,
        )

        // 两个书源的序号与标题完全一致时不需要改名，但仍要计为已迁移（否则缓存清单不会刷新）
        assertEquals(1, count)
        assertTrue(published(newDir, oldChapter).isFile)
    }

    @Test
    fun `chapter num match requires similar title`() {
        val oldDir = File(cacheRoot, "old").apply { mkdirs() }
        val newDir = File(cacheRoot, "new")
        val oldChapter = chapter(1, "第2章 风起云涌", "old")
        val newChapter = chapter(1, "第2章 风起云涌时", "new")

        val count = migrateFiles(
            oldDir,
            newDir,
            cached(oldDir, listOf(oldChapter)),
            listOf(newChapter),
            SourceChangeCacheMigrator.MODE_TITLE,
        )

        assertEquals(1, count)
        assertTrue(published(newDir, newChapter).isFile)
    }

    @Test
    fun `different title with same chapter num is not migrated`() {
        val oldDir = File(cacheRoot, "old").apply { mkdirs() }
        val newDir = File(cacheRoot, "new")
        val oldChapter = chapter(1, "第2章 风起云涌", "old")
        val newChapter = chapter(1, "第2章 另一段故事", "new")

        val count = migrateFiles(
            oldDir,
            newDir,
            cached(oldDir, listOf(oldChapter)),
            listOf(newChapter),
            SourceChangeCacheMigrator.MODE_TITLE,
        )

        assertEquals(0, count)
        // 一章都配不上时旧缓存原样保留，不做任何破坏性操作
        assertTrue(File(oldDir, oldChapter.getFileName()).isFile)
    }

    @Test
    fun `index mode pairs by order even when titles differ`() {
        val oldDir = File(cacheRoot, "old").apply { mkdirs() }
        val newDir = File(cacheRoot, "new")
        val oldFirst = chapter(0, "第1章 风起", "old")
        val oldSecond = chapter(1, "第2章 云涌", "old")
        val newFirst = chapter(0, "第一章 少年", "new")
        val newSecond = chapter(1, "第二章 出山", "new")

        val count = migrateFiles(
            oldDir,
            newDir,
            cached(oldDir, listOf(oldFirst, oldSecond)),
            listOf(newFirst, newSecond),
            SourceChangeCacheMigrator.MODE_INDEX,
        )

        assertEquals(2, count)
        assertEquals("正文:第1章 风起", published(newDir, newFirst).readText())
        assertEquals("正文:第2章 云涌", published(newDir, newSecond).readText())
    }

    @Test
    fun `index mode ignores volume chapters on both sides`() {
        val oldDir = File(cacheRoot, "old").apply { mkdirs() }
        val newDir = File(cacheRoot, "new")
        val oldChapter = chapter(3, "第3章 风起", "old")
        // 新书源目录里多出一个分卷节点，不能让它把正文序号整体错开
        val newVolume = chapter(0, "第一卷 少年", "new", isVolume = true)
        val newChapter = chapter(1, "第一章 完全不同", "new")

        val count = migrateFiles(
            oldDir,
            newDir,
            cached(oldDir, listOf(oldChapter)),
            listOf(newVolume, newChapter),
            SourceChangeCacheMigrator.MODE_INDEX,
        )

        assertEquals(1, count)
        assertEquals("正文:第3章 风起", published(newDir, newChapter).readText())
    }

    @Test
    fun `existing new cache dir is merged not replaced`() {
        val oldDir = File(cacheRoot, "old").apply { mkdirs() }
        val newDir = File(cacheRoot, "new").apply { mkdirs() }
        val newChapter = chapter(0, "第1章 风起", "new")
        File(newDir, "keep.txt").writeText("新书源自己的文件")

        val count = migrateFiles(
            oldDir,
            newDir,
            cached(oldDir, listOf(chapter(0, "第1章 风起", "old"))),
            listOf(newChapter),
            SourceChangeCacheMigrator.MODE_TITLE,
        )

        assertEquals(1, count)
        assertEquals("新书源自己的文件", File(newDir, "keep.txt").readText())
        assertTrue(published(newDir, newChapter).isFile)
    }

    @Test
    fun `chapter already cached by new source is kept`() {
        val oldDir = File(cacheRoot, "old").apply { mkdirs() }
        val newDir = File(cacheRoot, "new").apply { mkdirs() }
        val newChapter = chapter(0, "第1章 风起", "new")
        File(newDir, newChapter.getFileName()).writeText("新书源的正文")

        val count = migrateFiles(
            oldDir,
            newDir,
            cached(oldDir, listOf(chapter(0, "第1章 风起", "old"))),
            listOf(newChapter),
            SourceChangeCacheMigrator.MODE_TITLE,
        )

        assertEquals(0, count)
        assertEquals("新书源的正文", File(newDir, newChapter.getFileName()).readText())
    }

    @Test
    fun `remove same title marker is migrated together`() {
        val oldDir = File(cacheRoot, "old").apply { mkdirs() }
        val newDir = File(cacheRoot, "new")
        val oldChapter = chapter(0, "第1章 风起", "old")
        val newChapter = chapter(0, "第1章 风起", "new")
        val cachedChapters = cached(oldDir, listOf(oldChapter))
        val oldNr = File(oldDir, oldChapter.getFileName().substringBeforeLast('.') + ".nr")
        oldNr.writeText("1")

        migrateFiles(
            oldDir,
            newDir,
            cachedChapters,
            listOf(newChapter),
            SourceChangeCacheMigrator.MODE_TITLE,
        )

        assertTrue(ManagedChapterCache.read(newDir, ManagedChapterCache.Kind.TEXT, newChapter.getFileName())!!.nrPresent)
    }
    @Test
    fun `delete during publication cancels old generation without recreating target book`() {
        val oldDir = File(cacheRoot, "cancel-old").apply { mkdirs() }
        val newDir = File(cacheRoot, "cancel-new")
        val oldChapter = chapter(0, "风起", "cancel-old")
        val newChapter = chapter(0, "风起", "cancel-new")
        val count = migrateFiles(oldDir, newDir, cached(oldDir, listOf(oldChapter)),
            listOf(newChapter), SourceChangeCacheMigrator.MODE_INDEX,
            beforePublish = { _, _ -> ManagedChapterCache.deleteBook(newDir) })
        assertEquals(0, count)
        assertFalse(newDir.exists())
        assertEquals("正文:风起", File(oldDir, oldChapter.getFileName()).readText())
    }

    @Test
    fun `empty file and directory legacy bodies remain unchanged and create no managed entry`() {
        listOf(false, true).forEach { directory ->
            val oldDir = File(cacheRoot, "blocked-old-$directory").apply { mkdirs() }
            val newDir = File(cacheRoot, "blocked-new-$directory").apply { mkdirs() }
            val oldChapter = chapter(0, "风起", "blocked-old-$directory")
            val newChapter = chapter(0, "风起", "blocked-new-$directory")
            val target = File(newDir, newChapter.getFileName())
            if (directory) assertTrue(target.mkdir()) else target.writeText("")
            assertEquals(0, migrateFiles(oldDir, newDir, cached(oldDir, listOf(oldChapter)),
                listOf(newChapter), SourceChangeCacheMigrator.MODE_INDEX))
            assertEquals(directory, target.isDirectory)
            assertTrue(ManagedChapterCache.entries(newDir).isEmpty())
            if (!directory) assertEquals("", target.readText())
        }
    }

    @Test
    fun `default publisher uses complete managed body without creating legacy target`() {
        val oldDir = File(cacheRoot, "default-old").apply { mkdirs() }
        val newDir = File(cacheRoot, "default-new")
        val oldChapter = chapter(0, "风起", "default-old")
        val newChapter = chapter(0, "风起", "default-new")
        assertEquals(1, SourceChangeCacheMigrator.migrateFiles(oldDir, newDir,
            cached(oldDir, listOf(oldChapter)), listOf(newChapter), SourceChangeCacheMigrator.MODE_INDEX))
        assertFalse(File(newDir, newChapter.getFileName()).exists())
        assertEquals("正文:风起", published(newDir, newChapter).readText())
    }

    @Test
    fun `second source change reads committed managed source and retains both originals`() {
        val first = File(cacheRoot, "first").apply { mkdirs() }
        val second = File(cacheRoot, "second")
        val third = File(cacheRoot, "third")
        val a = chapter(0, "风起", "first")
        val b = chapter(0, "风起", "second")
        val c = chapter(0, "风起", "third")
        assertEquals(1, migrateFiles(first, second, cached(first, listOf(a)), listOf(b), SourceChangeCacheMigrator.MODE_INDEX))
        assertEquals(1, migrateFiles(second, third,
            listOf(SourceChangeCacheMigrator.CachedChapter(b, 0, b.getFileName())), listOf(c), SourceChangeCacheMigrator.MODE_INDEX))
        assertEquals("正文:风起", published(third, c).readText())
        assertEquals("正文:风起", published(second, b).readText())
        assertEquals("正文:风起", File(first, a.getFileName()).readText())
    }

    @Test
    fun `migrate uses captured old chapter snapshot after database directory was replaced`() {
        val oldBook = Book(bookUrl = "old-book", name = "换源快照测试")
        val newBook = oldBook.copy(bookUrl = "new-book", origin = "new-origin")
        val oldDir = File(cacheRoot, "captured-old").apply { mkdirs() }
        val newDir = File(cacheRoot, "new")
        val capturedChapter = chapter(0, "第1章 风起", oldBook.bookUrl)
        val replacementChapter = chapter(0, "第一章 风起", newBook.bookUrl)
        File(oldDir, capturedChapter.getFileName()).writeText("captured chapter body")

        val context = mockk<Context>(relaxed = true)
        mockkStatic("splitties.init.AppCtxKt")
        every { appCtx } returns context
        every { context.getExternalFilesDir(any()) } returns oldDir
        every { context.filesDir } returns oldDir
        mockkObject(BookHelp)
        try {
            every { BookHelp.getCacheDir(oldBook) } returns oldDir
            every { BookHelp.getCacheDir(newBook) } returns newDir

            val oldGeneration = ManagedChapterCache.generation(oldDir)
            val newGeneration = ManagedChapterCache.generation(newDir)
            assertEquals(
                0,
                SourceChangeCacheMigrator.migrate(
                    oldBook, newBook, listOf(replacementChapter),
                    mode = SourceChangeCacheMigrator.MODE_NONE,
                    oldChapterSnapshot = listOf(capturedChapter),
                ),
            )
            assertEquals("captured chapter body", File(oldDir, capturedChapter.getFileName()).readText())
            assertFalse(newDir.exists())
            assertEquals(oldGeneration, ManagedChapterCache.generation(oldDir))
            assertEquals(newGeneration, ManagedChapterCache.generation(newDir))

            assertEquals(
                1,
                SourceChangeCacheMigrator.migrate(
                    oldBook,
                    newBook,
                    listOf(replacementChapter),
                    mode = SourceChangeCacheMigrator.MODE_TITLE,
                    oldChapterSnapshot = listOf(capturedChapter),
                ),
            )
            assertEquals(
                "captured chapter body",
                published(newDir, replacementChapter).readText(),
            )
        } finally {
            unmockkObject(BookHelp)
            unmockkStatic("splitties.init.AppCtxKt")
        }
    }

}
