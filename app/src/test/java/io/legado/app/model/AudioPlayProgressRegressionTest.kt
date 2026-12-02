package io.legado.app.model

import io.legado.app.MainDispatcherRule
import io.legado.app.constant.AppLog
import io.legado.app.data.AppDatabase
import io.legado.app.data.appDb
import io.legado.app.data.dao.BookDao
import io.legado.app.data.dao.BookChapterDao
import io.legado.app.data.entities.Book
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.book.ContentProcessor
import io.mockk.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.*

/** Executes real saveRead work to check call-time coordinates and queued write order. */
@OptIn(ExperimentalCoroutinesApi::class)
class AudioPlayProgressRegressionTest {
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())
    private val dao = mockk<BookDao>()
    private val chapters = mockk<BookChapterDao>()
    private val database = mockk<AppDatabase>()
    private data class Write(val url: String, val chapter: Int, val position: Int, val variable: String? = null)
    private val writes = mutableListOf<Write>()
    private var previousBook: Book? = null
    private var previousIndex = 0
    private var previousPosition = 0

    @Before fun setup() {
        previousBook = AudioPlay.book
        previousIndex = AudioPlay.durChapterIndex
        previousPosition = AudioPlay.durChapterPos
        mockkStatic("io.legado.app.data.AppDatabaseKt")
        every { appDb } returns database
        every { database.bookDao } returns dao
        every { database.bookChapterDao } returns chapters
        every { chapters.getChapter(any<String>(), any<Int>()) } returns null
        every { dao.saveAudioProgress(any(), any(), any(), any(), any()) } answers {
            writes += Write(arg(0), arg(1), arg(2), arg(4))
        }
        every { dao.saveAudioChapterTitle(any(), any(), any()) } returns Unit
        mockkObject(Coroutine.Companion)
        every { Coroutine.async<Unit>(any(), any(), any(), any(), any(), any()) } answers {
            Coroutine(
                scope = arg<CoroutineScope>(0), context = main.dispatcher,
                startOption = arg(2), executeContext = main.dispatcher,
                semaphore = arg(4), block = arg(5)
            )
        }
    }

    @After fun cleanup() {
        AudioPlay.book = previousBook
        AudioPlay.durChapterIndex = previousIndex
        AudioPlay.durChapterPos = previousPosition
        unmockkObject(Coroutine.Companion)
        unmockkStatic("io.legado.app.data.AppDatabaseKt")
    }

    @Test fun `saveRead freezes position before asynchronous work starts`() = runTest(main.dispatcher) {
        AudioPlay.book = Book(bookUrl = "audio-test-A", durChapterIndex = 2)
        AudioPlay.durChapterIndex = 2
        AudioPlay.durChapterPos = 120000
        AudioPlay.saveRead()
        // No scheduler advance: the production save body has not started.
        AudioPlay.durChapterPos = 125000
        advanceUntilIdle()
        assertEquals(listOf(Write("audio-test-A", 2, 120000)), writes)
    }

    @Test fun `queued old book save must not read new book chapter or position`() = runTest(main.dispatcher) {
        AudioPlay.book = Book(bookUrl = "audio-test-A", durChapterIndex = 2)
        AudioPlay.durChapterIndex = 2
        AudioPlay.durChapterPos = 120000
        AudioPlay.saveRead()
        // Isolates resetData's identity replacement without starting an Android service.
        AudioPlay.book = Book(bookUrl = "audio-test-B", durChapterIndex = 7)
        AudioPlay.durChapterIndex = 7
        AudioPlay.durChapterPos = 9000
        AudioPlay.saveRead()
        advanceUntilIdle()
        assertEquals(listOf(Write("audio-test-A", 2, 120000), Write("audio-test-B", 7, 9000)), writes)
    }

    @Test fun `same book writes preserve each submitted snapshot in order`() = runTest(main.dispatcher) {
        AudioPlay.book = Book(bookUrl = "audio-test-A", durChapterIndex = 2)
        AudioPlay.durChapterIndex = 2
        AudioPlay.durChapterPos = 10000
        AudioPlay.saveRead()
        AudioPlay.durChapterPos = 20000
        AudioPlay.saveRead()
        advanceUntilIdle()
        assertEquals(listOf(Write("audio-test-A", 2, 10000), Write("audio-test-A", 2, 20000)), writes)
    }

    @Test fun `detached A boundary writes A without changing current B coordinates`() = runTest(main.dispatcher) {
        AudioPlay.book = Book(bookUrl = "A-bound", durChapterIndex = 2)
        AudioPlay.durChapterIndex = 2
        val a = AudioPlay.playbackBinding()!!
        AudioPlay.bindPlayer(a)
        try {
            AudioPlay.book = Book(bookUrl = "B-bound", durChapterIndex = 7)
            AudioPlay.durChapterIndex = 7
            AudioPlay.durChapterPos = 9000
            AudioPlay.playbackBinding()
            assertTrue(AudioPlay.playerProgress(a, 120480, true))
            assertEquals(9000, AudioPlay.durChapterPos)
            advanceUntilIdle()
            assertEquals(listOf(Write("A-bound", 2, 120480)), writes)
        } finally { AudioPlay.releasePlayer(a) }
    }

    @Test fun `same chapter seek rejects old bound sample before seek intent arrives`() = runTest(main.dispatcher) {
        AudioPlay.book = Book(bookUrl = "A-seek", durChapterIndex = 2)
        AudioPlay.durChapterIndex = 2
        val before = AudioPlay.playbackBinding()!!
        AudioPlay.bindPlayer(before)
        try {
            // Service is not running in JVM. This executes the real pre-intent model path.
            AudioPlay.adjustProgress(30000)
            assertFalse(AudioPlay.playerProgress(before, 120480, true))
            advanceUntilIdle()
            assertEquals(listOf(Write("A-seek", 2, 30000)), writes)
            assertEquals(30000, AudioPlay.durChapterPos)
        } finally { AudioPlay.releasePlayer(before) }
    }

    @Test fun `A B A ignores delayed sample from original A at same chapter`() = runTest(main.dispatcher) {
        AudioPlay.book = Book(bookUrl = "A-repeat", durChapterIndex = 2)
        AudioPlay.durChapterIndex = 2
        val a = AudioPlay.playbackBinding()!!
        AudioPlay.bindPlayer(a)
        try {
            AudioPlay.book = Book(bookUrl = "B-repeat", durChapterIndex = 7)
            AudioPlay.durChapterIndex = 7
            AudioPlay.playbackBinding()
            AudioPlay.book = Book(bookUrl = "A-repeat", durChapterIndex = 2)
            AudioPlay.durChapterIndex = 2
            AudioPlay.durChapterPos = 5000
            AudioPlay.playbackBinding()
            assertFalse(AudioPlay.playerProgress(a, 120480, true))
            advanceUntilIdle()
            assertTrue(writes.isEmpty())
            assertEquals(5000, AudioPlay.durChapterPos)
        } finally { AudioPlay.releasePlayer(a) }
    }

    @Test fun `late A boundary does not advance B throttle`() = runTest(main.dispatcher) {
        AudioPlay.book = Book(bookUrl = "A-throttle", durChapterIndex = 2)
        AudioPlay.durChapterIndex = 2
        val a = AudioPlay.playbackBinding()!!
        AudioPlay.bindPlayer(a)
        try {
            AudioPlay.book = Book(bookUrl = "B-throttle", durChapterIndex = 7)
            AudioPlay.durChapterIndex = 7
            val b = AudioPlay.playbackBinding()!!
            assertTrue(AudioPlay.playerProgress(a, 120480, true))
            assertTrue(AudioPlay.playerProgress(b, 9000, false))
            advanceUntilIdle()
            assertEquals(listOf(Write("A-throttle", 2, 120480), Write("B-throttle", 7, 9000)), writes)
        } finally { AudioPlay.releasePlayer(a) }
    }

    @Test fun `variable is captured at submission not read when queued IO starts`() = runTest(main.dispatcher) {
        val original = Book(bookUrl = "A-var", durChapterIndex = 2, variable = "before")
        AudioPlay.book = original
        AudioPlay.durChapterIndex = 2
        AudioPlay.durChapterPos = 120000
        AudioPlay.saveRead()
        original.variable = "after"
        advanceUntilIdle()
        assertEquals(listOf(Write("A-var", 2, 120000, "before")), writes)
    }

    @Test fun `first callback receives original book and its variable is visible to next save`() = runTest(main.dispatcher) {
        val original = Book(bookUrl = "A-callback", durChapterIndex = 2)
        original.setUseReplaceRule(false)
        val chapter = mockk<BookChapter>()
        val processor = mockk<ContentProcessor>()
        mockkObject(ContentProcessor.Companion, SourceCallBack, AppLog)
        try {
            every { ContentProcessor.get(any<String>(), any<String>()) } returns processor
            every { processor.getTitleReplaceRules() } returns emptyList()
            every { chapter.getDisplayTitle(any(), any(), any(), any()) } returns "Chapter"
            every { chapters.getChapter("A-callback", 2) } returns chapter
            every { AppLog.put(any(), any(), any(), any(), any()) } just Runs
            every { SourceCallBack.callBackBook(any(), any(), any(), any(), any()) } answers {
                assertSame(original, arg<Book?>(2))
                arg<Book>(2).variable = "from callback"
            }
            AudioPlay.book = original
            AudioPlay.durChapterIndex = 2
            AudioPlay.durChapterPos = 120000
            AudioPlay.saveRead(first = true)
            advanceUntilIdle()
            assertEquals("from callback", AudioPlay.book!!.variable)
            AudioPlay.saveRead()
            advanceUntilIdle()
            assertEquals("from callback", writes.last().variable)
            verify(exactly = 1) { SourceCallBack.callBackBook(SourceCallBack.SAVE_READ, any(), original, chapter, any()) }
        } finally { unmockkObject(ContentProcessor.Companion, SourceCallBack, AppLog) }
    }
}
