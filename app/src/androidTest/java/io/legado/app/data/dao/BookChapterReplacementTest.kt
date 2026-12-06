package io.legado.app.data.dao

import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.data.AppDatabase
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 使用隔离的 Room 数据库验证目录与书籍元数据一同提交。 */
@RunWith(AndroidJUnit4::class)
class BookChapterReplacementTest {
    private lateinit var database: AppDatabase
    private lateinit var dao: BookChapterDao
    private lateinit var original: Book
    private lateinit var oldChapters: List<BookChapter>

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java
        ).build()
        dao = database.bookChapterDao
        oldChapters = chapters("old", 3)
        original = Book(
            bookUrl = BOOK_URL, name = "Replacement fixture", author = "Test",
            tocUrl = "old-toc", totalChapterNum = oldChapters.size,
            latestChapterTitle = oldChapters.last().title, lastCheckTime = 1L
        )
        database.bookDao.insert(original)
        dao.insert(*oldChapters.toTypedArray())
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun shorterDirectoryReplacesAllOldRowsAndUpdatesMetadata() {
        val other = Book(bookUrl = "other-book", name = "Other", author = "Test")
        val otherChapter = BookChapter(url = "other-chapter", bookUrl = other.bookUrl)
        database.bookDao.insert(other)
        dao.insert(otherChapter)
        val replacement = chapters("new", 2)
        val refreshed = refreshedBook("new", replacement)

        dao.replaceForBook(refreshed, replacement)

        assertEquals(replacement, dao.getChapterList(BOOK_URL))
        assertMetadata(refreshed)
        assertEquals(listOf(otherChapter), dao.getChapterList(other.bookUrl))
    }

    @Test
    fun insertionFailureRestoresOldDirectoryAndMetadata() {
        val replacement = chapters("new", 2)
        val orphan = BookChapter(url = "orphan", bookUrl = "missing-book")

        assertThrows(SQLiteConstraintException::class.java) {
            dao.replaceForBook(refreshedBook("new", replacement), replacement + orphan)
        }

        assertEquals(oldChapters, dao.getChapterList(BOOK_URL))
        assertMetadata(original)
        assertTrue(dao.getChapterList("missing-book").isEmpty())
    }

    @Test
    fun bookUpdateFailureRollsBackAlreadyInsertedDirectory() {
        val other = Book(bookUrl = "other-book", name = "Other", author = "Test")
        database.bookDao.insert(other)
        val replacement = chapters("new", 2)
        val conflictingBook = refreshedBook("new", replacement).copy(
            name = other.name, author = other.author
        )

        assertThrows(SQLiteConstraintException::class.java) {
            dao.replaceForBook(conflictingBook, replacement)
        }

        assertEquals(oldChapters, dao.getChapterList(BOOK_URL))
        assertMetadata(original)
        assertEquals(other.name, database.bookDao.getBook(other.bookUrl)?.name)
    }

    @Test
    fun emptyDirectoryClearsRowsAndCommitsMatchingMetadata() {
        val refreshed = refreshedBook("empty", emptyList())

        dao.replaceForBook(refreshed, emptyList())

        assertTrue(dao.getChapterList(BOOK_URL).isEmpty())
        assertMetadata(refreshed)
    }

    @Test
    fun overlappingReplacementsCannotMixRowsFromDifferentRefreshes() {
        val paused = CountDownLatch(1)
        val release = CountDownLatch(1)
        val secondStarted = CountDownLatch(1)
        val firstChapters = chapters("first", 3)
        val secondChapters = chapters("second", 2)
        // 在删除后、DAO 将待插入的输入列表转为数组时暂停。
        val blockingChapters = object : AbstractList<BookChapter>() {
            override val size = firstChapters.size

            override fun get(index: Int): BookChapter {
                assertTrue("Replacement must keep deletion inside its transaction", database.inTransaction())
                paused.countDown()
                check(release.await(10, TimeUnit.SECONDS))
                return firstChapters[index]
            }
        }
        val executor = Executors.newFixedThreadPool(2)
        try {
            val first = executor.submit {
                dao.replaceForBook(refreshedBook("first", firstChapters), blockingChapters)
            }
            assertTrue(paused.await(10, TimeUnit.SECONDS))
            val second = executor.submit {
                secondStarted.countDown()
                dao.replaceForBook(refreshedBook("second", secondChapters), secondChapters)
            }
            assertTrue(secondStarted.await(10, TimeUnit.SECONDS))
            assertThrows(TimeoutException::class.java) { second.get(200, TimeUnit.MILLISECONDS) }
            release.countDown()
            first.get(10, TimeUnit.SECONDS)
            second.get(10, TimeUnit.SECONDS)

            assertEquals(secondChapters, dao.getChapterList(BOOK_URL))
            assertMetadata(refreshedBook("second", secondChapters))
        } finally {
            release.countDown()
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS))
        }
    }

    @Test
    fun incrementalSavePreservesUnloadedOldChaptersAndRollsBackOnFailure() {
        val partial = chapters("partial", 1)
        val refreshed = refreshedBook("partial", partial)
        dao.replaceForBook(refreshed, partial, incremental = true)
        val expected = dao.getChapterList(BOOK_URL)
        assertEquals(3, expected.size)
        assertMetadata(refreshed)

        assertThrows(SQLiteConstraintException::class.java) {
            dao.replaceForBook(original, listOf(BookChapter(url = "bad", bookUrl = "missing-book")), incremental = true)
        }
        assertEquals(expected, dao.getChapterList(BOOK_URL))
        assertMetadata(refreshed)
        dao.replaceForBook(original, oldChapters)
        assertEquals(oldChapters, dao.getChapterList(BOOK_URL))
        assertMetadata(original)
    }

    @Test
    fun changedBookUrlAndMetadataCommitTogether() {
        val newBook = original.copy(bookUrl = "changed-book", tocUrl = "changed-toc")
        val replacement = chapters("changed", 2).map { it.copy(bookUrl = newBook.bookUrl) }
        dao.replaceForBook(newBook, replacement, oldBookUrl = BOOK_URL)
        assertEquals(null, database.bookDao.getBook(BOOK_URL))
        assertTrue(dao.getChapterList(BOOK_URL).isEmpty())
        assertEquals(replacement, dao.getChapterList(newBook.bookUrl))
        assertEquals(newBook.tocUrl, database.bookDao.getBook(newBook.bookUrl)?.tocUrl)
    }

    private fun chapters(prefix: String, count: Int) = List(count) { index ->
        BookChapter(url = "$prefix-$index", title = "$prefix $index", bookUrl = BOOK_URL, index = index)
    }

    private fun refreshedBook(prefix: String, chapters: List<BookChapter>) = original.copy(
        tocUrl = "$prefix-toc", totalChapterNum = chapters.size,
        latestChapterTitle = chapters.lastOrNull()?.title, lastCheckTime = 2L
    )

    private fun assertMetadata(expected: Book) {
        val actual = requireNotNull(database.bookDao.getBook(BOOK_URL))
        // Book.equals 只比较 URL，因此显式断言刷新后的字段。
        assertEquals(expected.name, actual.name)
        assertEquals(expected.tocUrl, actual.tocUrl)
        assertEquals(expected.totalChapterNum, actual.totalChapterNum)
        assertEquals(expected.latestChapterTitle, actual.latestChapterTitle)
        assertEquals(expected.lastCheckTime, actual.lastCheckTime)
    }

    private companion object {
        const val BOOK_URL = "chapter-replacement-test"
    }
}
