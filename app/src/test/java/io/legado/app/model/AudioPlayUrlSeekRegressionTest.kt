package io.legado.app.model

import com.jeremyliao.liveeventbus.LiveEventBus
import io.legado.app.MainDispatcherRule
import io.legado.app.data.AppDatabase
import io.legado.app.data.appDb
import io.legado.app.data.dao.BookChapterDao
import io.legado.app.data.dao.BookDao
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.domain.model.AudioPlaybackKey
import io.legado.app.help.book.CacheManifestHelper
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.model.webBook.WebBook
import io.legado.app.service.AudioPlayService
import io.mockk.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.*

/** Real loadOrUpPlayUrl -> getContent callbacks -> play, with only IO/service boundaries mocked. */
@OptIn(ExperimentalCoroutinesApi::class)
class AudioPlayUrlSeekRegressionTest {
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())
    private val dao = mockk<BookDao>(relaxed = true)
    private val chapters = mockk<BookChapterDao>()
    private val database = mockk<AppDatabase>()
    private val response = CompletableDeferred<String>()
    private val queuedResponses = mutableListOf<CompletableDeferred<String>>()
    private val original = Book(bookUrl = "url-seek-A", durChapterIndex = 2)
    private val lyric = "[00:00]Test lyric"
    private val chapter = BookChapter(bookUrl = original.bookUrl, index = 2, title = "Chapter", end = 300000).apply {
        // Missing variables fall back to RuleBigDataHelp's real Android file storage.
        variableMap["lyric"] = lyric
    }
    private val loadingUpdates = mutableListOf<Boolean>()
    private val lyricUpdates = mutableListOf<String?>()
    private val callback = object : AudioPlay.CallBack {
        override fun upLoading(loading: Boolean) { loadingUpdates.add(loading) }
        override fun upLyric(lyric: String?) { lyricUpdates.add(lyric) }
        override fun upLyricP(position: Int) = Unit
    }
    private var oldCallback: AudioPlay.CallBack? = null
    private var oldBook: Book? = null
    private var oldSource: BookSource? = null
    private var oldChapter: BookChapter? = null
    private var oldIndex = 0
    private var oldPosition = 0
    private var oldSize = 0
    private var oldSimulatedSize = 0
    private var oldUrl = ""
    private var oldLyric: String? = null
    private var oldLoading = emptyList<AudioPlaybackKey>()

    @Before fun setup() {
        oldCallback = AudioPlay.callback
        oldBook = AudioPlay.book
        oldSource = AudioPlay.bookSource
        oldChapter = AudioPlay.durChapter
        oldIndex = AudioPlay.durChapterIndex
        oldPosition = AudioPlay.durChapterPos
        oldSize = AudioPlay.durAudioSize
        oldSimulatedSize = AudioPlay.simulatedChapterSize
        oldUrl = AudioPlay.durPlayUrl
        oldLyric = AudioPlay.durLyric
        oldLoading = AudioPlay.loadingChapters.toList()
        mockkStatic("io.legado.app.data.AppDatabaseKt", LiveEventBus::class.java.name)
        every { appDb } returns database
        every { database.bookDao } returns dao
        every { database.bookChapterDao } returns chapters
        every { chapters.getChapter(original.bookUrl, 2) } returns chapter
        every { LiveEventBus.get<Any>(any()) } returns mockk(relaxed = true)
        mockkObject(Coroutine.Companion, CacheManifestHelper, WebBook, AudioPlayService.Companion)
        every { AudioPlayService.isRun } returns false
        every { CacheManifestHelper.read(any<Book>()) } returns null
        every { CacheManifestHelper.cachedMediaUrl(any(), any(), any()) } returns null
        every { CacheManifestHelper.recoverLegacyMediaUrl(any()) } returns null
        every { Coroutine.async<Unit>(any(), any(), any(), any(), any(), any()) } answers {
            Coroutine(scope = arg<CoroutineScope>(0), context = main.dispatcher,
                startOption = arg(2), executeContext = main.dispatcher,
                semaphore = arg(4), block = arg(5))
        }
        every { WebBook.getContent(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } answers {
            val deferred = synchronized(queuedResponses) {
                if (queuedResponses.isEmpty()) response else queuedResponses.removeAt(0)
            }
            Coroutine(scope = AudioPlay, context = main.dispatcher, executeContext = main.dispatcher) {
                deferred.await()
            }
        }
        mockkObject(AudioPlay)
        every { AudioPlay.play() } returns Unit
        AudioPlay.callback = callback
        AudioPlay.book = original
        AudioPlay.bookSource = BookSource()
        AudioPlay.durChapterIndex = 2
        AudioPlay.durChapterPos = 10000
        AudioPlay.durPlayUrl = ""
        AudioPlay.simulatedChapterSize = 10
        AudioPlay.loadingChapters.clear()
    }

    @After fun cleanup() {
        response.cancel()
        queuedResponses.forEach { it.cancel() }
        queuedResponses.clear()
        AudioPlay.callback = oldCallback
        AudioPlay.book = oldBook
        AudioPlay.bookSource = oldSource
        AudioPlay.durChapter = oldChapter
        AudioPlay.durChapterIndex = oldIndex
        AudioPlay.durChapterPos = oldPosition
        AudioPlay.durAudioSize = oldSize
        AudioPlay.simulatedChapterSize = oldSimulatedSize
        AudioPlay.durPlayUrl = oldUrl
        AudioPlay.durLyric = oldLyric
        AudioPlay.loadingChapters.clear()
        AudioPlay.loadingChapters.addAll(oldLoading)
        unmockkObject(AudioPlay, Coroutine.Companion, CacheManifestHelper, WebBook, AudioPlayService.Companion)
        unmockkStatic("io.legado.app.data.AppDatabaseKt", LiveEventBus::class.java.name)
    }

    @Test fun `seeks during URL loading still play resolved URL with latest model position`() = runTest(main.dispatcher) {
        AudioPlay.loadOrUpPlayUrl()
        runCurrent()
        val before = AudioPlay.playbackBinding()!!
        AudioPlay.bindPlayer(before)
        try {
            AudioPlay.adjustProgress(30000)
            AudioPlay.loadOrUpPlayUrl()
            runCurrent()
            AudioPlay.adjustProgress(45000)
            AudioPlay.loadOrUpPlayUrl()
            runCurrent()
            verify(exactly = 1) { WebBook.getContent(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }
            assertFalse(AudioPlay.isCurrent(before))
            assertFalse(AudioPlay.playerProgress(before, 120480, true))
            assertEquals("", AudioPlay.durPlayUrl)
            assertEquals(listOf(true), loadingUpdates)
            assertTrue(lyricUpdates.isEmpty())
            verify(exactly = 0) { AudioPlay.play() }
            response.complete("https://audio.test/chapter.mp3")
            advanceUntilIdle()
            assertEquals("https://audio.test/chapter.mp3", AudioPlay.durPlayUrl)
            assertEquals(45000, AudioPlay.durChapterPos)
            assertEquals(45000, original.durChapterPos)
            assertEquals(lyric, AudioPlay.durLyric)
            assertEquals(listOf(lyric), lyricUpdates)
            assertEquals(listOf(true), loadingUpdates)
            verify(exactly = 1) { AudioPlay.play() }
            verify(exactly = 1) { WebBook.getContent(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }
            assertTrue(AudioPlay.loadingChapters.none { it.bookUrl == original.bookUrl && it.chapterIndex == 2 })
        } finally {
            AudioPlay.releasePlayer(before)
        }
    }

    @Test fun `seek after chapter replacement cannot adopt old URL response`() = runTest(main.dispatcher) {
        AudioPlay.loadOrUpPlayUrl()
        runCurrent()
        AudioPlay.durChapterIndex = 3
        original.durChapterIndex = 3
        AudioPlay.adjustProgress(30000)
        response.complete("https://audio.test/old-chapter.mp3")
        advanceUntilIdle()
        assertEquals("", AudioPlay.durPlayUrl)
        verify(exactly = 0) { AudioPlay.play() }
    }

    @Test fun `repeated finish cannot remove retry loading key in same generation`() = runTest(main.dispatcher) {
        AudioPlay.loadOrUpPlayUrl()
        runCurrent()
        val pending = AudioPlay::class.java.getDeclaredField("pendingPlayUrlLoad").apply { isAccessible = true }
        val oldLoad = pending.get(AudioPlay)!!
        val finish = AudioPlay::class.java.getDeclaredMethod("finishPlayUrlLoad", oldLoad.javaClass).apply {
            isAccessible = true
        }
        val key = AudioPlay.playbackBinding()!!.key
        finish.invoke(AudioPlay, oldLoad)
        assertFalse(AudioPlay.loadingChapters.contains(key))
        AudioPlay.loadOrUpPlayUrl()
        runCurrent()
        val retry = pending.get(AudioPlay)
        assertNotSame(oldLoad, retry)
        assertTrue(AudioPlay.loadingChapters.contains(key))
        finish.invoke(AudioPlay, oldLoad)
        assertSame(retry, pending.get(AudioPlay))
        assertTrue(AudioPlay.loadingChapters.contains(key))
        response.complete("https://audio.test/retry.mp3")
        advanceUntilIdle()
        assertFalse(AudioPlay.loadingChapters.contains(key))
    }

    @Test fun `stale empty response does not publish lyric or access toast boundary`() = runTest(main.dispatcher) {
        AudioPlay.loadOrUpPlayUrl()
        runCurrent()
        val bookB = Book(bookUrl = "url-seek-B", durChapterIndex = 2)
        AudioPlay.book = bookB
        AudioPlay.durLyric = "B lyric"
        response.complete("")
        advanceUntilIdle()
        assertTrue(lyricUpdates.isEmpty())
        assertEquals("B lyric", AudioPlay.durLyric)
        assertEquals("", AudioPlay.durPlayUrl)
        verify(exactly = 0) { AudioPlay.play() }
    }

    @Test fun `stale failure cannot clear current loading indicator`() = runTest(main.dispatcher) {
        mockkObject(io.legado.app.constant.AppLog)
        try {
            every { io.legado.app.constant.AppLog.put(any<String>(), any<Throwable>(), any<Boolean>()) } returns Unit
            AudioPlay.loadOrUpPlayUrl()
            runCurrent()
            AudioPlay.book = Book(bookUrl = "url-seek-B", durChapterIndex = 2)
            response.completeExceptionally(IllegalStateException("obsolete A"))
            advanceUntilIdle()
            assertEquals(listOf(true), loadingUpdates)
            assertTrue(lyricUpdates.isEmpty())
            assertTrue(AudioPlay.loadingChapters.isEmpty())
        } finally {
            unmockkObject(io.legado.app.constant.AppLog)
        }
    }

    @Test fun `same chapter index across books keeps B URL request live`() = runTest(main.dispatcher) {
        val bookB = Book(bookUrl = "url-seek-B", durChapterIndex = 2)
        val chapterB = BookChapter(bookUrl = bookB.bookUrl, index = 2, title = "B chapter", end = 300000).apply {
            // Keep the JVM fixture independent of RuleBigDataHelp's Android storage.
            variableMap["lyric"] = lyric
        }
        val responseB = CompletableDeferred<String>()
        every { chapters.getChapter(bookB.bookUrl, 2) } returns chapterB

        AudioPlay.loadOrUpPlayUrl()
        runCurrent()
        queuedResponses += responseB
        AudioPlay.book = bookB
        AudioPlay.bookSource = BookSource()
        AudioPlay.durChapterIndex = 2
        AudioPlay.durPlayUrl = ""
        AudioPlay.loadOrUpPlayUrl()
        runCurrent()

        verify(exactly = 2) { WebBook.getContent(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }
        response.complete("https://audio.test/obsolete-A.mp3")
        advanceUntilIdle()
        assertEquals("", AudioPlay.durPlayUrl)
        responseB.complete("https://audio.test/current-B.mp3")
        advanceUntilIdle()
        assertEquals("https://audio.test/current-B.mp3", AudioPlay.durPlayUrl)
        verify(exactly = 1) { AudioPlay.play() }
    }

    @Test fun `A B A same chapter old completion cannot remove current A loading key`() = runTest(main.dispatcher) {
        val bookB = Book(bookUrl = "url-seek-B", durChapterIndex = 2)
        val chapterB = BookChapter(bookUrl = bookB.bookUrl, index = 2, title = "B chapter", end = 300000).apply {
            // Keep the JVM fixture independent of RuleBigDataHelp's Android storage.
            variableMap["lyric"] = lyric
        }
        val responseB = CompletableDeferred<String>()
        val responseA2 = CompletableDeferred<String>()
        every { chapters.getChapter(bookB.bookUrl, 2) } returns chapterB

        AudioPlay.loadOrUpPlayUrl()
        runCurrent()
        queuedResponses += responseB
        AudioPlay.book = bookB
        AudioPlay.bookSource = BookSource()
        AudioPlay.durChapterIndex = 2
        AudioPlay.durPlayUrl = ""
        AudioPlay.loadOrUpPlayUrl()
        runCurrent()
        queuedResponses += responseA2
        AudioPlay.book = original
        AudioPlay.bookSource = BookSource()
        AudioPlay.durChapterIndex = 2
        AudioPlay.durPlayUrl = ""
        AudioPlay.loadOrUpPlayUrl()
        runCurrent()

        verify(exactly = 3) { WebBook.getContent(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }
        response.complete("https://audio.test/obsolete-A1.mp3")
        advanceUntilIdle()
        AudioPlay.loadOrUpPlayUrl()
        runCurrent()
        verify(exactly = 3) { WebBook.getContent(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }
        responseB.complete("https://audio.test/obsolete-B.mp3")
        responseA2.complete("https://audio.test/current-A2.mp3")
        advanceUntilIdle()
        assertEquals("https://audio.test/current-A2.mp3", AudioPlay.durPlayUrl)
        verify(exactly = 1) { AudioPlay.play() }
    }
}
