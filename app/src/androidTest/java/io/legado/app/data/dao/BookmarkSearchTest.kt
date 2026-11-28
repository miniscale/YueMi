package io.legado.app.data.dao

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.data.AppDatabase
import io.legado.app.data.entities.Bookmark
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BookmarkSearchTest {

    private lateinit var database: AppDatabase
    private lateinit var dao: BookmarkDao

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java
        ).build()
        dao = database.bookmarkDao
        // Reverse insertion order so assertions also verify chapterIndex/chapterPos ordering.
        dao.insert(
            *listOf(
                bookmark(1, chapterPos = 10, chapterName = MATCH),
                bookmark(2, bookText = MATCH),
                bookmark(3, chapterIndex = 1, content = MATCH),
                bookmark(4, chapterIndex = 2, chapterName = MATCH, bookText = MATCH, content = MATCH),
                bookmark(5, chapterIndex = 3),
                bookmark(
                    6, bookAuthor = OTHER_AUTHOR,
                    chapterName = MATCH, bookText = MATCH, content = MATCH
                ),
                bookmark(
                    7, bookName = OTHER_BOOK,
                    chapterName = MATCH, bookText = MATCH, content = MATCH
                )
            ).reversed().toTypedArray()
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun defaultArgumentsSearchAllThreeFieldsWithoutDuplicates() = runBlocking {
        assertEquals(
            listOf(2L, 1L, 3L, 4L),
            dao.flowSearch(BOOK_NAME, BOOK_AUTHOR, KEY).firstIds()
        )
    }

    @Test
    fun everyTwoFieldCombinationMatchesEitherSelectedField() = runBlocking {
        assertEquals(
            listOf(2L, 1L, 4L),
            dao.flowSearch(BOOK_NAME, BOOK_AUTHOR, KEY, true, true, false).firstIds()
        )
        assertEquals(
            listOf(1L, 3L, 4L),
            dao.flowSearch(BOOK_NAME, BOOK_AUTHOR, KEY, true, false, true).firstIds()
        )
        assertEquals(
            listOf(2L, 3L, 4L),
            dao.flowSearch(BOOK_NAME, BOOK_AUTHOR, KEY, false, true, true).firstIds()
        )
    }

    @Test
    fun singleFieldSelectionExcludesMatchesFromOtherFields() = runBlocking {
        assertEquals(
            listOf(1L, 4L),
            dao.flowSearch(BOOK_NAME, BOOK_AUTHOR, KEY, true, false, false).firstIds()
        )
        assertEquals(
            listOf(2L, 4L),
            dao.flowSearch(BOOK_NAME, BOOK_AUTHOR, KEY, false, true, false).firstIds()
        )
        assertEquals(
            listOf(3L, 4L),
            dao.flowSearch(BOOK_NAME, BOOK_AUTHOR, KEY, false, false, true).firstIds()
        )
    }

    @Test
    fun noSelectedFieldsReturnsWholeBookEvenWhenKeywordDoesNotMatch() = runBlocking {
        assertEquals(
            listOf(2L, 1L, 3L, 4L, 5L),
            dao.flowSearch(BOOK_NAME, BOOK_AUTHOR, "missing", false, false, false).firstIds()
        )
    }

    @Test
    fun searchRequiresBothExactBookNameAndAuthor() = runBlocking {
        assertEquals(
            listOf(6L),
            dao.flowSearch(BOOK_NAME, OTHER_AUTHOR, KEY).firstIds()
        )
        assertEquals(
            listOf(7L),
            dao.flowSearch(OTHER_BOOK, BOOK_AUTHOR, KEY).firstIds()
        )
        assertEquals(
            emptyList<Long>(),
            dao.flowSearch(OTHER_BOOK, OTHER_AUTHOR, KEY).firstIds()
        )
        assertEquals(
            emptyList<Long>(),
            dao.flowSearch(OTHER_BOOK, OTHER_AUTHOR, KEY, false, false, false).firstIds()
        )
    }

    private suspend fun Flow<List<Bookmark>>.firstIds(): List<Long> = withTimeout(5_000) {
        first().map { it.time }
    }

    private fun bookmark(
        id: Long,
        bookName: String = BOOK_NAME,
        bookAuthor: String = BOOK_AUTHOR,
        chapterIndex: Int = 0,
        chapterPos: Int = 0,
        chapterName: String = "chapter",
        bookText: String = "excerpt",
        content: String = "note"
    ) = Bookmark(
        time = id,
        bookName = bookName,
        bookAuthor = bookAuthor,
        chapterIndex = chapterIndex,
        chapterPos = chapterPos,
        chapterName = chapterName,
        bookText = bookText,
        content = content
    )

    private companion object {
        const val BOOK_NAME = "测试书"
        const val BOOK_AUTHOR = "测试作者"
        const val OTHER_BOOK = "其他书"
        const val OTHER_AUTHOR = "其他作者"
        const val KEY = "命中"
        const val MATCH = "前缀命中后缀"
    }
}
