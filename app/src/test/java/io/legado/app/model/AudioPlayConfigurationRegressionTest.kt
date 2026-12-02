package io.legado.app.model

import android.content.Context
import android.content.Intent
import io.legado.app.MainDispatcherRule
import io.legado.app.data.AppDatabase
import io.legado.app.data.appDb
import io.legado.app.data.dao.BookDao
import io.legado.app.data.entities.Book
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.service.AudioPlayService
import io.mockk.*
import com.jeremyliao.liveeventbus.LiveEventBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.*

/** Exercises the production setters and repository with delayed IO. */
@OptIn(ExperimentalCoroutinesApi::class)
class AudioPlayConfigurationRegressionTest {
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())
    private val dao = mockk<BookDao>()
    private val database = mockk<AppDatabase>()
    private val context = mockk<Context>(relaxed = true)
    private val writes = mutableListOf<Pair<String, Book.ReadConfig>>()
    private var oldBook: Book? = null
    private var oldMode = AudioPlay.PlayMode.LIST_END_STOP

    @Before fun setup() {
        oldBook = AudioPlay.book
        oldMode = AudioPlay.playMode
        mockkStatic("io.legado.app.data.AppDatabaseKt", LiveEventBus::class.java.name)
        every { appDb } returns database
        every { database.bookDao } returns dao
        every { LiveEventBus.get<AudioPlay.PlayMode>(any()) } returns mockk(relaxed = true)
        every { dao.saveAudioReadConfig(any(), any()) } answers {
            writes += arg<String>(0) to Book.Converters().stringToReadConfig(arg(1))!!
        }
        // Keep exercising the production service command without invoking Android's JVM stubs.
        mockkConstructor(Intent::class)
        every { anyConstructed<Intent>().setAction(any()) } answers { self as Intent }
        every { anyConstructed<Intent>().putExtra(any<String>(), any<Float>()) } answers { self as Intent }
        mockkObject(Coroutine.Companion, AudioPlayService.Companion)
        every { AudioPlayService.isRun } returns true
        every { Coroutine.async<Unit>(any(), any(), any(), any(), any(), any()) } answers {
            Coroutine(scope = arg<CoroutineScope>(0), context = main.dispatcher,
                startOption = arg(2), executeContext = main.dispatcher,
                semaphore = arg(4), block = arg(5))
        }
        AudioPlay.registerService(context)
        AudioPlay.playMode = AudioPlay.PlayMode.LIST_END_STOP
    }

    @After fun cleanup() {
        AudioPlay.book = oldBook
        AudioPlay.playMode = oldMode
        AudioPlay.unregisterService()
        unmockkConstructor(Intent::class)
        unmockkObject(Coroutine.Companion, AudioPlayService.Companion)
        unmockkStatic("io.legado.app.data.AppDatabaseKt", LiveEventBus::class.java.name)
    }

    @Test fun `mode and speed persist independent snapshots in setter order`() = runTest(main.dispatcher) {
        val book = Book(bookUrl = "config-A", readConfig = Book.ReadConfig(openCredits = 15))
        AudioPlay.book = book
        AudioPlay.changePlayMode()
        AudioPlay.setSpeed(1.5f)
        AudioPlay.changePlayMode()
        // Mutating the same config and replacing selection before IO must not alter queued values.
        book.setPlaySpeed(2f)
        AudioPlay.book = Book(bookUrl = "config-B")
        assertTrue(writes.isEmpty())
        advanceUntilIdle()
        assertEquals(listOf("config-A", "config-A", "config-A"), writes.map { it.first })
        assertEquals(listOf(1, 1, 2), writes.map { it.second.playMode })
        assertEquals(listOf(1f, 1.5f, 1.5f), writes.map { it.second.playSpeed })
        assertTrue(writes.all { it.second.openCredits == 15 })
        verify(exactly = 0) { dao.update(any<Book>()) }
        verify(exactly = 0) { dao.saveAudioProgress(any(), any(), any(), any(), any()) }
    }
}
