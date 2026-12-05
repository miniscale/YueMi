package io.legado.app.help.book

import android.content.Context
import splitties.init.appCtx
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import com.google.gson.Gson
import io.legado.app.constant.BookType
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** 清单批量查询的工作量及历史地址恢复；只替换磁盘和媒体缓存边界。 */
class CacheManifestHelperTest {
    private val book = Book(bookUrl = "https://test.local/book", type = BookType.audio)
    private val chapter = BookChapter(index = 1, url = "chapter-1", resourceUrl = "current")

    @Before
    fun setUp() {
        mockkObject(CacheManifestHelper, recordPrivateCalls = true)
        every { CacheManifestHelper.isMediaCached(any(), any()) } returns false
        every { CacheManifestHelper["contentMediaUrl"](any<Book>(), any<BookChapter>()) } returns null
    }

    @After
    fun tearDown() {
        unmockkObject(CacheManifestHelper)
    }

    @Test
    fun `current cached URL skips manifest traversal and content IO`() {
        val records = CountingList(listOf(CacheChapterManifest(index = 1, resourceUrl = "recorded")))
        every { CacheManifestHelper.isMediaCached("current", book) } returns true

        assertEquals("current", CacheManifestHelper.cachedMediaUrl(book, chapter, CacheBookManifest(chapters = records)))

        assertEquals(0, records.reads)
        verify(exactly = 0) { CacheManifestHelper["contentMediaUrl"](book, chapter) }
        verify(exactly = 1) { CacheManifestHelper.isMediaCached("current", book) }
    }

    @Test
    fun `recorded cached URL skips content IO after current URL misses`() {
        val manifest = CacheBookManifest(chapters = listOf(CacheChapterManifest(index = 1, resourceUrl = "recorded")))
        every { CacheManifestHelper.isMediaCached("recorded", book) } returns true

        assertEquals("recorded", CacheManifestHelper.cachedMediaUrl(book, chapter, manifest))

        verify(exactly = 1) { CacheManifestHelper.isMediaCached("current", book) }
        verify(exactly = 1) { CacheManifestHelper.isMediaCached("recorded", book) }
        verify(exactly = 0) { CacheManifestHelper["contentMediaUrl"](book, chapter) }
    }

    @Test
    fun `duplicate current and recorded URL is checked only once`() {
        val manifest = CacheBookManifest(chapters = listOf(CacheChapterManifest(index = 1, resourceUrl = "current")))

        assertNull(CacheManifestHelper.cachedMediaUrl(book, chapter, manifest))

        verify(exactly = 1) { CacheManifestHelper.isMediaCached("current", book) }
        verify(exactly = 1) { CacheManifestHelper["contentMediaUrl"](book, chapter) }
    }

    @Test
    fun `content fallback already verifies the URL and is not checked twice`() {
        every { CacheManifestHelper["contentMediaUrl"](book, chapter) } answers {
            if (CacheManifestHelper.isMediaCached("legacy", book)) "legacy" else null
        }
        every { CacheManifestHelper.isMediaCached("legacy", book) } returns true

        assertEquals("legacy", CacheManifestHelper.cachedMediaUrl(book, chapter, null))

        verify(exactly = 1) { CacheManifestHelper.isMediaCached("legacy", book) }
    }

    @Test
    fun `lookup preserves first duplicate and index precedence before URL fallback`() {
        val byUrl = CacheChapterManifest(index = 9, url = "chapter-1", resourceUrl = "url-first")
        val byIndex = CacheChapterManifest(index = 1, url = "different", resourceUrl = "index-first")
        val manifest = CacheBookManifest(chapters = listOf(
            byUrl, byIndex,
            byIndex.copy(resourceUrl = "index-second"),
            byUrl.copy(index = 10, resourceUrl = "url-second"),
        ))

        assertSame(byIndex, CacheManifestHelper.manifestChapter(manifest, chapter))
        assertEquals("index-first", CacheManifestHelper.manifestMediaUrl(manifest, chapter))
        assertSame(byUrl, CacheManifestHelper.manifestChapter(manifest, chapter.copy(index = 20)))
        assertNull(CacheManifestHelper.manifestChapter(manifest, chapter.copy(index = 20, url = "missing")))
        assertNull(CacheManifestHelper.manifestMediaUrl(
            manifest.copy(chapters = listOf(byIndex.copy(resourceUrl = ""), byUrl)), chapter,
        ))
    }

    @Test
    fun `batch lookup traverses a thousand chapter manifest only once`() {
        val records = CountingList(List(1000) { CacheChapterManifest(index = it, url = "chapter-$it") })
        val manifest = CacheBookManifest(chapters = records)

        repeat(2) {
            repeat(1000) { index ->
                val query = chapter.copy(index = index, url = "chapter-$index")
                assertEquals(index, CacheManifestHelper.manifestChapter(manifest, query)?.index)
                assertEquals("chapter-$index", CacheManifestHelper.manifestMediaUrl(manifest, query))
            }
        }

        assertTrue("Repeated queries must not rescan the chapter list: ${records.reads}", records.reads <= 2000)
    }

    @Test
    fun `derived lookup is not serialized and copies and JSON rebuild their own index`() {
        val first = CacheChapterManifest(index = 1, resourceUrl = "old")
        val manifest = CacheBookManifest(chapters = listOf(first))
        assertSame(first, CacheManifestHelper.manifestChapter(manifest, chapter))
        val gson = Gson()
        val json = gson.toJson(manifest)

        assertFalse(json.contains("chapterLookup"))
        assertFalse(json.contains("byIndex"))
        assertEquals("old", CacheManifestHelper.manifestMediaUrl(gson.fromJson(json, CacheBookManifest::class.java), chapter))
        assertEquals("new", CacheManifestHelper.manifestMediaUrl(
            manifest.copy(chapters = listOf(first.copy(resourceUrl = "new"))), chapter,
        ))
    }

    @Test
    fun `refresh checks a missing media URL only once`() {
        every { CacheManifestHelper.read(book) } returns null
        every { CacheManifestHelper.cachedMediaUrl(book, any(), null) } returns null
        val cacheDir = java.nio.file.Files.createTempDirectory("media-manifest").toFile()
        // 必须先隔离 appCtx，再触发 BookHelp 的目录静态初始化。
        val context = mockk<Context>(relaxed = true)
        mockkStatic("splitties.init.AppCtxKt")
        every { appCtx } returns context
        every { context.getExternalFilesDir(any()) } returns cacheDir
        every { context.filesDir } returns cacheDir
        mockkObject(BookHelp)
        every { BookHelp.getCacheDir(any()) } returns cacheDir
        try {
            val refreshed = CacheManifestHelper.refresh(book, listOf(chapter))!!
            assertEquals(0, refreshed.cachedChapterCount)
            assertFalse(refreshed.chapters.single().cached)
            verify(exactly = 1) { CacheManifestHelper.cachedMediaUrl(book, chapter, null) }
        } finally {
            unmockkObject(BookHelp)
            unmockkStatic("splitties.init.AppCtxKt")
            cacheDir.deleteRecursively()
        }
    }

    private class CountingList<T>(private val values: List<T>) : AbstractList<T>() {
        var reads = 0
            private set
        override val size: Int get() = values.size
        override fun get(index: Int): T {
            reads++
            return values[index]
        }
    }
}
