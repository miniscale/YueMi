package io.legado.app.model

import io.legado.app.MainDispatcherRule
import io.legado.app.data.AppDatabase
import io.legado.app.data.appDb
import io.legado.app.data.dao.BookDao
import io.legado.app.data.entities.Book
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Executes real AudioPlay + Repository + coroutine queue on the real shared IO executor. */
@OptIn(ExperimentalCoroutinesApi::class)
class AudioPlayProgressIoOrderTest {
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())

    @Test fun `a blocked first DAO write cannot be overtaken by the second snapshot`() {
        val database = mockk<AppDatabase>()
        val dao = mockk<BookDao>()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val finished = CountDownLatch(2)
        val writes = Collections.synchronizedList(mutableListOf<Int>())
        val oldBook = AudioPlay.book
        val oldIndex = AudioPlay.durChapterIndex
        val oldPosition = AudioPlay.durChapterPos
        mockkStatic("io.legado.app.data.AppDatabaseKt")
        every { appDb } returns database
        every { database.bookDao } returns dao
        every { dao.saveAudioProgress(any(), any(), any(), any(), any()) } answers {
            val position = arg<Int>(2)
            if (position == 10000) {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS)) { "Test did not release first write" }
            }
            writes += position
            finished.countDown()
        }
        try {
            AudioPlay.book = Book(bookUrl = "audio-io-order", durChapterIndex = 2)
            AudioPlay.durChapterIndex = 2
            AudioPlay.durChapterPos = 10000
            AudioPlay.saveRead()
            assertTrue("Real IO writer did not enter DAO", entered.await(5, TimeUnit.SECONDS))
            AudioPlay.durChapterPos = 20000
            AudioPlay.saveRead()
            assertEquals(emptyList<Int>(), writes.toList())
            release.countDown()
            assertTrue("Both writes must complete", finished.await(5, TimeUnit.SECONDS))
            assertEquals(listOf(10000, 20000), writes.toList())
        } finally {
            release.countDown()
            // Drain the same executor before replacing the globals used by the test fixture.
            AudioPlay.executor.submit {}.get(5, TimeUnit.SECONDS)
            AudioPlay.book = oldBook
            AudioPlay.durChapterIndex = oldIndex
            AudioPlay.durChapterPos = oldPosition
            unmockkStatic("io.legado.app.data.AppDatabaseKt")
        }
    }
}
