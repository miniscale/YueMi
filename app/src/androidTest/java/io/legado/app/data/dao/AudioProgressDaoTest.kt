package io.legado.app.data.dao

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.data.AppDatabase
import io.legado.app.data.entities.Book
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Verifies the real SQLite progress updates without opening the user's database. */
@RunWith(AndroidJUnit4::class)
class AudioProgressDaoTest {
    private lateinit var database: AppDatabase
    private lateinit var dao: BookDao

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java
        ).build()
        dao = database.bookDao
        dao.insert(Book(
            bookUrl = "audio-dao-test", name = "Audio DAO fixture", author = "Test",
            durChapterIndex = 2, durChapterPos = 1000, durChapterTitle = "Chapter 2",
            lastCheckCount = 5, customTag = "preserve-tag", customCoverUrl = "preserve-cover",
            group = 8L, canUpdate = false, order = 17
        ))
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun progressUpdatesOwnedColumnsAndPreservesBookSettings() {
        dao.saveAudioProgress("audio-dao-test", 3, 120480, 123456L, "{\"position\":\"saved\"}")
        val saved = requireNotNull(dao.getBook("audio-dao-test"))
        assertEquals(3, saved.durChapterIndex)
        assertEquals(120480, saved.durChapterPos)
        assertEquals(123456L, saved.durChapterTime)
        assertEquals(0, saved.lastCheckCount)
        assertEquals("{\"position\":\"saved\"}", saved.variable)
        assertEquals("preserve-tag", saved.customTag)
        assertEquals("preserve-cover", saved.customCoverUrl)
        assertEquals(8L, saved.group)
        assertEquals(false, saved.canUpdate)
        assertEquals(17, saved.order)
    }

    @Test
    fun lateTitleForPreviousChapterCannotOverwriteCurrentTitle() {
        dao.saveAudioProgress("audio-dao-test", 3, 2000, 123456L, null)
        dao.saveAudioChapterTitle("audio-dao-test", 3, "Chapter 3")
        dao.saveAudioChapterTitle("audio-dao-test", 2, "Late Chapter 2")
        val saved = requireNotNull(dao.getBook("audio-dao-test"))
        assertEquals(3, saved.durChapterIndex)
        assertEquals("Chapter 3", saved.durChapterTitle)
    }

    @Test
    fun updatesForMissingBookDoNotCreateOrChangeAnotherBook() {
        dao.saveAudioProgress("missing-audio-book", 9, 9000, 123456L, null)
        dao.saveAudioChapterTitle("missing-audio-book", 2, "Missing")
        val saved = requireNotNull(dao.getBook("audio-dao-test"))
        assertEquals(2, saved.durChapterIndex)
        assertEquals(1000, saved.durChapterPos)
        assertEquals("Chapter 2", saved.durChapterTitle)
        assertEquals(null, dao.getBook("missing-audio-book"))
    }
}
