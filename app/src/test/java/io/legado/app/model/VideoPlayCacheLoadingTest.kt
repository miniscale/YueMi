package io.legado.app.model

import com.shuyu.gsyvideoplayer.video.StandardGSYVideoPlayer
import io.legado.app.MainDispatcherRule
import io.legado.app.constant.AppLog
import io.legado.app.data.AppDatabase
import io.legado.app.data.appDb
import io.legado.app.data.dao.BookChapterDao
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.help.book.CacheManifestHelper
import io.legado.app.help.book.getDanmaku
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.exoplayer.ExoPlayerHelper
import io.legado.app.model.webBook.WebBook
import io.mockk.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/** 调用真实 startPlay，只隔离磁盘、网络与播放器边界，不复制加载流程。 */
@OptIn(ExperimentalCoroutinesApi::class)
class VideoPlayCacheLoadingTest {
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())
    private val player = mockk<StandardGSYVideoPlayer>(relaxed = true)
    private val book = Book(bookUrl = "video-cache-test")
    private val chapter = BookChapter(bookUrl = book.bookUrl, url = "chapter", title = "第一集")
    private val source = mockk<BookSource>(relaxed = true)
    private val database = mockk<AppDatabase>()
    private val chapters = mockk<BookChapterDao>(relaxed = true)
    private val cacheUrl = "https://video.test/cached.mp4"
    private val networkUrl = "https://video.test/network.mp4"

    @Before fun setup() {
        mockkObject(Coroutine.Companion, CacheManifestHelper, ExoPlayerHelper, WebBook, AppLog, VideoPlay)
        mockkStatic("io.legado.app.help.book.BookChapterExtensionsKt", "io.legado.app.data.AppDatabaseKt")
        every { appDb } returns database
        every { database.bookChapterDao } returns chapters
        every { player.getCurrentPlayer() } returns player
        every { VideoPlay.autoPlay } returns true
        every { source.getHeaderMap(any()) } returns hashMapOf("Referer" to "https://video.test/")
        every { source.getKey() } returns "https://video.test/"
        every { CacheManifestHelper.read(any<Book>()) } returns null
        every { CacheManifestHelper.cachedMediaUrl(any(), any(), any()) } returns cacheUrl
        every { CacheManifestHelper.recoverLegacyMediaUrl(any()) } returns null
        every { any<BookChapter>().getDanmaku() } returns "弹幕"
        every { ExoPlayerHelper.videoBookCacheDir(book) } returns File("video-test-cache")
        every { AppLog.put(any<String>(), any<Throwable>(), any<Boolean>()) } returns Unit
        // 调度器可控，但仍断言生产入口要求 IO，并保留真实 Coroutine 链和取消语义。
        every { Coroutine.async<Unit>(any(), any(), any(), any(), any(), any()) } answers {
            assertEquals(Dispatchers.IO, arg(1))
            Coroutine(scope = arg<CoroutineScope>(0), context = main.dispatcher,
                startOption = arg(2), executeContext = main.dispatcher,
                semaphore = arg(4), block = arg(5))
        }
        VideoPlay.source = source
        VideoPlay.book = book
        VideoPlay.singleUrl = false
        VideoPlay.episodes = listOf(chapter)
        VideoPlay.chapterInVolumeIndex = 0
        VideoPlay.durChapterPos = 0
        VideoPlay.videoUrl = null
    }

    @After fun cleanup() {
        VideoPlay.stopLoading()
        VideoPlay.source = null
        VideoPlay.book = null
        VideoPlay.chapter = null
        VideoPlay.episodes = null
        VideoPlay.videoUrl = null
        VideoPlay.danmakuStr = null
        VideoPlay.danmakuFile = null
        unmockkStatic("io.legado.app.help.book.BookChapterExtensionsKt", "io.legado.app.data.AppDatabaseKt")
        unmockkObject(Coroutine.Companion, CacheManifestHelper, ExoPlayerHelper, WebBook, AppLog, VideoPlay)
    }

    @Test fun `cached lookup and danmaku wait for background dispatch and cache skips network`() = runTest(main.dispatcher) {
        VideoPlay.startPlay(player)
        assertTrue(isLoading())
        verify(exactly = 0) { CacheManifestHelper.read(any<Book>()) }
        verify(exactly = 0) { CacheManifestHelper.cachedMediaUrl(any(), any(), any()) }
        verify(exactly = 0) { chapter.getDanmaku() }
        advanceUntilIdle()
        assertEquals(cacheUrl, VideoPlay.videoUrl)
        assertEquals("弹幕", VideoPlay.danmakuStr)
        assertFalse(isLoading())
        verify(exactly = 0) { CacheManifestHelper.recoverLegacyMediaUrl(any()) }
        coVerify(exactly = 0) { WebBook.getContentAwait(any(), any(), any(), any(), any()) }
        verify { player.mapHeadData = match { it["Referer"] == "https://video.test/" } }
        verify(exactly = 1) { player.setUp(cacheUrl, false, any<File>(), chapter.title) }
        verify(exactly = 1) { player.startPlayLogic() }
    }

    @Test fun `legacy recovery is deferred and its URL takes precedence over network`() = runTest(main.dispatcher) {
        every { CacheManifestHelper.cachedMediaUrl(any(), any(), any()) } returns null
        every { CacheManifestHelper.recoverLegacyMediaUrl(book) } returns cacheUrl
        VideoPlay.startPlay(player)
        verify(exactly = 0) { CacheManifestHelper.recoverLegacyMediaUrl(any()) }
        advanceUntilIdle()
        assertEquals(cacheUrl, VideoPlay.videoUrl)
        coVerify(exactly = 0) { WebBook.getContentAwait(any(), any(), any(), any(), any()) }
    }

    @Test fun `cache miss falls back to content and persists its network URL`() = runTest(main.dispatcher) {
        every { CacheManifestHelper.cachedMediaUrl(any(), any(), any()) } returns null
        coEvery { WebBook.getContentAwait(source, book, chapter, any(), any()) } returns networkUrl
        VideoPlay.startPlay(player)
        advanceUntilIdle()
        assertEquals(networkUrl, VideoPlay.videoUrl)
        assertFalse(isLoading())
        verify { chapters.upResourceUrl(book.bookUrl, chapter.url, networkUrl) }
        verify { player.setUp(networkUrl, false, any<File>(), chapter.title) }
    }

    @Test fun `chapter replacement drops old response and danmaku`() = runTest(main.dispatcher) {
        every { CacheManifestHelper.cachedMediaUrl(any(), any(), any()) } returns null
        val response = CompletableDeferred<String>()
        coEvery { WebBook.getContentAwait(any(), any(), any(), any(), any()) } coAnswers { response.await() }
        VideoPlay.startPlay(player)
        runCurrent()
        assertTrue(isLoading())
        VideoPlay.chapter = chapter.copy(url = "new-chapter")
        response.complete(networkUrl)
        advanceUntilIdle()
        assertNull(VideoPlay.videoUrl)
        assertNull(VideoPlay.danmakuStr)
        assertFalse(isLoading())
        verify(exactly = 0) { AppLog.put(any<String>(), any<Throwable>(), true) }
        verify(exactly = 0) { player.setUp(any<String>(), any<Boolean>(), any<File>(), any<String>()) }
    }

    @Test fun `new request wins even when an old request for the same chapter finishes later`() = runTest(main.dispatcher) {
        every { CacheManifestHelper.cachedMediaUrl(any(), any(), any()) } returns null
        val first = CompletableDeferred<String>()
        val second = CompletableDeferred<String>()
        var calls = 0
        coEvery { WebBook.getContentAwait(any(), any(), any(), any(), any()) } coAnswers {
            if (calls++ == 0) first.await() else second.await()
        }
        VideoPlay.startPlay(player)
        runCurrent()
        VideoPlay.startPlay(player)
        runCurrent()
        first.complete(networkUrl)
        runCurrent()
        assertNull(VideoPlay.videoUrl)
        assertTrue(isLoading())
        second.complete(cacheUrl)
        advanceUntilIdle()
        assertEquals(cacheUrl, VideoPlay.videoUrl)
        assertFalse(isLoading())
        verify(exactly = 0) { player.setUp(networkUrl, false, any<File>(), chapter.title) }
        verify(exactly = 1) { player.setUp(cacheUrl, false, any<File>(), chapter.title) }
    }

    @Test fun `late old response cannot overwrite the newer resource URL in memory or database`() = runTest(main.dispatcher) {
        every { CacheManifestHelper.cachedMediaUrl(any(), any(), any()) } returns null
        val first = CompletableDeferred<String>()
        val second = CompletableDeferred<String>()
        var calls = 0
        coEvery { WebBook.getContentAwait(any(), any(), any(), any(), any()) } coAnswers {
            if (calls++ == 0) first.await() else second.await()
        }
        VideoPlay.startPlay(player)
        runCurrent()
        VideoPlay.startPlay(player)
        runCurrent()
        second.complete(networkUrl)
        runCurrent()
        assertEquals(networkUrl, chapter.resourceUrl)
        first.complete(cacheUrl)
        advanceUntilIdle()
        assertEquals(networkUrl, VideoPlay.videoUrl)
        assertEquals(networkUrl, chapter.resourceUrl)
        verify(exactly = 1) { chapters.upResourceUrl(book.bookUrl, chapter.url, networkUrl) }
        verify(exactly = 0) { chapters.upResourceUrl(book.bookUrl, chapter.url, cacheUrl) }
        verify(exactly = 0) { player.setUp(cacheUrl, false, any<File>(), chapter.title) }
    }

    @Test fun `failed resource URL write leaves the chapter unchanged and reports the failure`() = runTest(main.dispatcher) {
        every { CacheManifestHelper.cachedMediaUrl(any(), any(), any()) } returns null
        coEvery { WebBook.getContentAwait(any(), any(), any(), any(), any()) } returns networkUrl
        val originalUrl = chapter.resourceUrl
        val failure = IllegalStateException("resource URL write failed")
        every { chapters.upResourceUrl(book.bookUrl, chapter.url, networkUrl) } throws failure
        VideoPlay.startPlay(player)
        advanceUntilIdle()
        assertEquals(originalUrl, chapter.resourceUrl)
        assertNull(VideoPlay.videoUrl)
        assertFalse(isLoading())
        verify {
            AppLog.put(any<String>(), match<Throwable> { it === failure || it.cause === failure }, true)
        }
    }

    @Test fun `stop loading prevents cached result from starting playback`() = runTest(main.dispatcher) {
        VideoPlay.startPlay(player)
        VideoPlay.stopLoading()
        advanceUntilIdle()
        assertNull(VideoPlay.videoUrl)
        assertFalse(isLoading())
        verify(exactly = 0) { AppLog.put(any<String>(), any<Throwable>(), true) }
        verify(exactly = 0) { player.setUp(any<String>(), any<Boolean>(), any<File>(), any<String>()) }
    }

    @Test fun `cache failure reports through existing error boundary and ends loading`() = runTest(main.dispatcher) {
        val failure = IllegalStateException("cache read failed")
        every { CacheManifestHelper.cachedMediaUrl(any(), any(), any()) } throws failure
        VideoPlay.startPlay(player)
        advanceUntilIdle()
        verify {
            AppLog.put(any<String>(), match<Throwable> { it === failure || it.cause === failure }, true)
        }
        assertNull(VideoPlay.videoUrl)
        assertFalse(isLoading())
    }

    private fun isLoading(): Boolean = VideoPlay::class.java.getDeclaredField("isLoading").run {
        isAccessible = true
        getBoolean(null)
    }
}
