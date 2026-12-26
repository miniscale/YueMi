package io.legado.app.data.dao

import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.constant.BookType
import io.legado.app.data.AppDatabase
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.domain.model.TocRefreshResult
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun sourceChangeAllowsOriginChangeAndAtomicallyReplacesBookAndChapters() {
        val replacement = chapters("new-source", 2).map { it.copy(bookUrl = "new-book-url") }
        val newBook = original.copy(
            bookUrl = "new-book-url", origin = "new-origin", originName = "New source",
            tocUrl = "new-toc", totalChapterNum = replacement.size,
        )

        assertTrue(dao.replaceForSourceChange(original, newBook, replacement))

        assertEquals(null, database.bookDao.getBook(original.bookUrl))
        assertTrue(dao.getChapterList(original.bookUrl).isEmpty())
        assertEquals(replacement, dao.getChapterList(newBook.bookUrl))
        assertEquals("new-origin", database.bookDao.getBook(newBook.bookUrl)?.origin)
    }

    @Test
    fun staleSnapshotAndOccupiedTargetRejectWithoutChangingBookOrChapters() {
        val changed = original.copy(durChapterPos = 9)
        database.bookDao.update(changed)
        val replacement = chapters("new", 2).map { it.copy(bookUrl = "new-book-url") }
        val target = original.copy(bookUrl = "new-book-url", origin = "new-origin")

        assertFalse(dao.replaceForSourceChange(original, target, replacement))
        assertEquals(oldChapters, dao.getChapterList(BOOK_URL))
        assertEquals(9, database.bookDao.getBook(BOOK_URL)?.durChapterPos)

        database.bookDao.insert(target.copy(name = "Occupied"))
        assertFalse(dao.replaceForSourceChange(changed, target, replacement))
        assertEquals("Occupied", database.bookDao.getBook(target.bookUrl)?.name)
        assertEquals(oldChapters, dao.getChapterList(BOOK_URL))
    }

    @Test
    fun sourceChangeChapterInsertFailureRollsBackBookAndOldDirectory() {
        val replacement = chapters("new", 2).map { it.copy(bookUrl = "new-book-url") }
        val newBook = original.copy(bookUrl = "new-book-url", origin = "new-origin")
        val invalid = replacement + BookChapter(url = "orphan", bookUrl = "missing-book")

        assertThrows(IllegalArgumentException::class.java) {
            dao.replaceForSourceChange(original, newBook, invalid)
        }

        assertEquals(original.origin, database.bookDao.getBook(BOOK_URL)?.origin)
        assertEquals(oldChapters, dao.getChapterList(BOOK_URL))
        assertEquals(null, database.bookDao.getBook(newBook.bookUrl))
    }

    @Test
    fun refreshKeepsProgressAndShelfChangesMadeDuringFetch() {
        val replacement = chapters("new", 4)
        val stale = refreshedBook("new", replacement)
        val current = original.copy(
            durChapterIndex = 2, durChapterPos = 37, durChapterTime = 123L, durChapterTitle = "正在读",
            durVolumeIndex = 1, chapterInVolumeIndex = 1, syncTime = 456L,
            group = 8L, order = 7, customTag = "新标签", customIntro = "新简介", customCoverUrl = "新封面",
            canUpdate = false, type = original.type or BookType.notShelf,
        ).apply { config.pageAnim = 3 }
        database.bookDao.update(current)

        assertTrue(dao.refreshForBook(stale, replacement))

        assertMetadata(stale)
        for (book in listOf(stale, requireNotNull(database.bookDao.getBook(BOOK_URL)))) {
            assertEquals(2, book.durChapterIndex)
            assertEquals(37, book.durChapterPos)
            assertEquals(123L, book.durChapterTime)
            assertEquals("正在读", book.durChapterTitle)
            assertEquals(1, book.durVolumeIndex)
            assertEquals(1, book.chapterInVolumeIndex)
            assertEquals(456L, book.syncTime)
            assertEquals(8L, book.group)
            assertEquals(7, book.order)
            assertEquals("新标签", book.customTag)
            assertEquals("新简介", book.customIntro)
            assertEquals("新封面", book.customCoverUrl)
            assertEquals(current.type, book.type)
            assertFalse(book.canUpdate)
            assertEquals(3, book.config.pageAnim)
        }
    }

    @Test
    fun localRuleChangeKeepsOtherSettingsAndRejectsOutdatedDirectory() {
        val current = original.copy().apply { config.pageAnim = 4 }
        database.bookDao.update(current)
        val replacement = chapters("new", 2)
        val edited = refreshedBook("new", replacement).apply { setSplitLongChapter(true) }
        assertTrue(dao.refreshForBook(edited, replacement, previous = original, updateTocRule = true))
        val result = requireNotNull(database.bookDao.getBook(BOOK_URL))
        assertTrue(result.getSplitLongChapter())
        assertEquals(4, result.config.pageAnim)
        assertEquals("new-toc", result.tocUrl)
        assertFalse(dao.refreshForBook(original.copy(), oldChapters, previous = original))
        assertEquals(replacement, dao.getChapterList(BOOK_URL))
    }

    @Test
    fun staleRefreshCannotRecreateDeletedBookOrOverwriteAnotherBook() {
        val other = original.copy(bookUrl = "other", name = "Other")
        database.bookDao.insert(other)
        val moved = original.copy(bookUrl = other.bookUrl)
        val partial = chapters("new", 1).map { it.copy(bookUrl = other.bookUrl) }
        assertFalse(dao.refreshForBook(moved, partial, BOOK_URL, incremental = true))
        assertEquals(other.name, database.bookDao.getBook(other.bookUrl)?.name)
        assertEquals(oldChapters, dao.getChapterList(BOOK_URL))

        database.bookDao.delete(original)
        assertFalse(dao.refreshForBook(original, oldChapters))
        assertFalse(dao.refreshForBook(moved, partial, BOOK_URL))
        assertEquals(null, database.bookDao.getBook(BOOK_URL))
        assertTrue(dao.getChapterList(other.bookUrl).isEmpty())
    }

    @Test
    fun lateFailureCannotFlagNewerRefreshAndCurrentFailureOnlyChangesErrorFlag() {
        val current = original.copy(lastCheckTime = 66L, durChapterPos = 87, type = BookType.audio)
        database.bookDao.update(current)
        dao.markRefreshError(BOOK_URL, original.origin, original.lastCheckTime)
        assertEquals(BookType.audio, database.bookDao.getBook(BOOK_URL)?.type)
        dao.markRefreshError(BOOK_URL, current.origin, current.lastCheckTime)
        val result = requireNotNull(database.bookDao.getBook(BOOK_URL))
        assertEquals(BookType.audio or BookType.updateError, result.type)
        assertEquals(87, result.durChapterPos)
        assertEquals(oldChapters, dao.getChapterList(BOOK_URL))
    }

    @Test
    fun urlChangeRollsBackDeletionOnWriteFailure() {
        val other = original.copy(bookUrl = "other", name = "Other")
        database.bookDao.insert(other)
        val moved = original.copy(bookUrl = "moved", name = other.name)
        val replacement = chapters("new", 1).map { it.copy(bookUrl = moved.bookUrl) }
        assertThrows(SQLiteConstraintException::class.java) {
            dao.refreshForBook(moved, replacement, BOOK_URL)
        }
        assertMetadata(original)
        assertEquals(oldChapters, dao.getChapterList(BOOK_URL))
        assertEquals(null, database.bookDao.getBook(moved.bookUrl))
    }

    @Test
    fun conflictingPrefixKeepsLastCommittedDirectoryUntilComplete() {
        val firstPage = chapters("first", 1)
        val committed = refreshedBook("first", firstPage)
        assertTrue(dao.refreshForBook(committed, firstPage, incremental = true, previous = original))
        val conflicting = firstPage + oldChapters[2].copy(index = 1)
        val pending = refreshedBook("pending", conflicting)

        assertEquals(
            TocRefreshResult.DEFERRED,
            dao.refreshBatchForBook(pending, conflicting, BOOK_URL, incremental = true, previous = committed),
        )
        assertMetadata(committed)
        assertEquals(3, committed.totalChapterNum)
        assertEquals(
            listOf(0 to "first-0", 1 to "old-1", 2 to "old-2"),
            dao.getChapterList(BOOK_URL).map { it.index to it.url },
        )

        val complete = refreshedBook("complete", conflicting)
        assertTrue(dao.refreshForBook(complete, conflicting, previous = committed))
        assertMetadata(complete)
        assertEquals(listOf(0 to "first-0", 1 to "old-2"), dao.getChapterList(BOOK_URL).map { it.index to it.url })
    }

    @Test
    fun conflictingMovedPrefixDoesNotMigrateBookUntilComplete() {
        val movedUrl = "moved"
        val reordered = oldChapters.reversed().mapIndexed { index, chapter ->
            chapter.copy(bookUrl = movedUrl, index = index)
        }
        val moved = refreshedBook("moved", reordered).copy(bookUrl = movedUrl)
        val prefix = reordered.take(1)

        assertFalse(dao.replaceForBook(moved, prefix, BOOK_URL, incremental = true))
        assertEquals(
            TocRefreshResult.DEFERRED,
            dao.refreshBatchForBook(moved, prefix, BOOK_URL, incremental = true, previous = original),
        )
        assertMetadata(original)
        assertEquals(oldChapters.map { it.index to it.url }, dao.getChapterList(BOOK_URL).map { it.index to it.url })
        assertEquals(null, database.bookDao.getBook(movedUrl))
        assertTrue(dao.getChapterList(movedUrl).isEmpty())

        assertTrue(dao.refreshForBook(moved, reordered, BOOK_URL, previous = original))
        assertEquals(null, database.bookDao.getBook(BOOK_URL))
        assertEquals(reordered.map { it.index to it.url }, dao.getChapterList(movedUrl).map { it.index to it.url })
        assertEquals(3, database.bookDao.getBook(movedUrl)?.totalChapterNum)
    }

    @Test
    fun progressiveUrlChangeRetainsOldTailUntilCompleteAndRollsBackFailure() {
        val moved = original.copy(bookUrl = "moved", totalChapterNum = 1)
        val replacement = chapters("new", 2).map { it.copy(bookUrl = moved.bookUrl) }
        assertTrue(dao.refreshForBook(moved, replacement.take(1), BOOK_URL, incremental = true))
        assertEquals(null, database.bookDao.getBook(BOOK_URL))
        val intermediate = dao.getChapterList(moved.bookUrl)
        assertEquals(listOf("new-0", "old-1", "old-2"), intermediate.map { it.url })
        assertTrue(intermediate.all { it.bookUrl == moved.bookUrl })
        assertEquals(3, moved.totalChapterNum)

        val complete = moved.copy(totalChapterNum = 2)
        assertThrows(IllegalArgumentException::class.java) {
            dao.refreshForBook(complete, replacement + oldChapters.last())
        }
        assertEquals(intermediate, dao.getChapterList(moved.bookUrl))
        assertEquals(3, database.bookDao.getBook(moved.bookUrl)?.totalChapterNum)
        assertTrue(dao.refreshForBook(complete, replacement))
        assertEquals(replacement, dao.getChapterList(moved.bookUrl))
        assertEquals(2, database.bookDao.getBook(moved.bookUrl)?.totalChapterNum)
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
