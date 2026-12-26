package io.legado.app.data.dao

import android.database.sqlite.SQLiteException
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.data.AppDatabase
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.Cache
import io.legado.app.data.entities.RssArticle
import io.legado.app.data.entities.RssReadRecord
import io.legado.app.data.entities.RssSource
import io.legado.app.data.entities.RssStar
import io.legado.app.data.entities.SourceRecycleBin
import io.legado.app.help.config.SourceConfig
import io.legado.app.help.source.SourceHelp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 验证书源更新在插入失败时保留原数据，并且迁移与回收站同事务提交。 */
@RunWith(AndroidJUnit4::class)
class SourceReplacementTransactionTest {
    private lateinit var database: AppDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java,
        ).build()
    }

    @After
    fun tearDown() = database.close()

    private fun seedBooks() {
        database.bookSourceDao.insert(
            BookSource(bookSourceUrl = "old", bookSourceName = "Old"),
            BookSource(bookSourceUrl = "target", bookSourceName = "Target"),
        )
        database.bookDao.insert(Book(bookUrl = "book", name = "Book", author = "Author", origin = "old"))
        database.cacheDao.insert(Cache("sourceVariable_old", "variable"))
    }

    // 回收写入测试库，避免读写设备的全局数据库和回收站开关。
    private fun saveBook(url: String, previous: String? = "old") = SourceHelp.saveEditedBookSource(
        previous, BookSource(bookSourceUrl = url, bookSourceName = "New"), database,
    ) { sources ->
        database.sourceRecycleBinDao.insert(*sources.map {
            SourceRecycleBin(key = it.bookSourceUrl, name = it.bookSourceName)
        }.toTypedArray())
    }

    private fun assertBooksUnchanged() {
        assertEquals("Old", database.bookSourceDao.getBookSource("old")?.bookSourceName)
        assertEquals("Target", database.bookSourceDao.getBookSource("target")?.bookSourceName)
        assertEquals("old", database.bookDao.getBook("book")?.origin)
        assertEquals("variable", database.cacheDao.get("sourceVariable_old")?.value)
        assertNull(database.sourceRecycleBinDao.getById(1))
    }

    @Test
    fun failedBookInsertKeepsSameUrlMovedAndOverwrittenSources() {
        seedBooks()
        database.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER fail_book BEFORE INSERT ON book_sources BEGIN SELECT RAISE(ABORT, 'fail'); END",
        )
        for (url in listOf("old", "unused", "target")) {
            assertThrows(SQLiteException::class.java) { saveBook(url) }
            assertBooksUnchanged()
            assertNull(database.bookSourceDao.getBookSource("unused"))
        }
    }

    @Test
    fun failedBookMigrationRollsBackBothSnapshotsAndAllowsRetry() {
        seedBooks()
        val sql = database.openHelper.writableDatabase
        sql.execSQL("CREATE TRIGGER fail_move BEFORE UPDATE OF origin ON books BEGIN SELECT RAISE(ABORT, 'fail'); END")
        assertThrows(SQLiteException::class.java) { saveBook("target") }
        assertBooksUnchanged()
        sql.execSQL("DROP TRIGGER fail_move")
        assertTrue(saveBook("target"))
        assertNull(database.bookSourceDao.getBookSource("old"))
        assertEquals("New", database.bookSourceDao.getBookSource("target")?.bookSourceName)
        assertEquals("target", database.bookDao.getBook("book")?.origin)
        assertNull(database.cacheDao.get("sourceVariable_old"))
        assertEquals("Old", database.sourceRecycleBinDao.getById(1)?.name)
        assertEquals("Target", database.sourceRecycleBinDao.getById(2)?.name)
    }

    @Test
    fun sameAddressDoesNotRecycleItselfAndNewSourceOnlyRecyclesTarget() {
        seedBooks()
        assertFalse(saveBook("old"))
        assertNull(database.sourceRecycleBinDao.getById(1))
        assertEquals("variable", database.cacheDao.get("sourceVariable_old")?.value)
        assertFalse(saveBook("target", previous = null))
        assertEquals("Target", database.sourceRecycleBinDao.getById(1)?.name)
        assertNull(database.sourceRecycleBinDao.getById(2))
    }

    @Test
    fun removingBookSourceScoreKeepsSimilarUrlScores() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = context.getSharedPreferences("SourceConfig", android.content.Context.MODE_PRIVATE)
        val source = "https://example.test/book"
        val similarSource = "https://example.test/book-archive"
        preferences.edit()
            .putInt(source, 3)
            .putInt("${source}_Title_Author", 1)
            .putInt(similarSource, 7)
            .putInt("${similarSource}_Title_Author", 2)
            .commit()

        SourceConfig.removeSource(source)

        assertNull(preferences.all[source])
        assertNull(preferences.all["${source}_Title_Author"])
        assertEquals(7, preferences.getInt(similarSource, 0))
        assertEquals(2, preferences.getInt("${similarSource}_Title_Author", 0))
    }

    private fun saveRss(url: String) = SourceHelp.saveEditedRssSource(
        "old", RssSource(sourceUrl = url, sourceName = "New"), database,
    ) { source ->
        database.sourceRecycleBinDao.insert(SourceRecycleBin(key = source.sourceUrl, name = source.sourceName))
    }

    @Test
    fun rssMigrationKeepsTargetConflictsAndMovesSameLinkInOtherSorts() {
        database.rssSourceDao.insert(
            RssSource(sourceUrl = "old", sourceName = "Old"),
            RssSource(sourceUrl = "target", sourceName = "Target"),
        )
        val stars = database.rssStarDao
        stars.insert(
            RssStar(origin = "target", link = "shared", sort = "news", title = "Target star"),
            RssStar(origin = "old", link = "shared", sort = "sports", title = "Old star"),
            RssStar(origin = "old", link = "other", title = "Other star"),
        )
        val articles = database.rssArticleDao
        articles.insert(
            RssArticle(origin = "target", link = "shared", sort = "news", title = "Target article"),
            RssArticle(origin = "old", link = "shared", sort = "news", title = "Old article"),
            RssArticle(origin = "old", link = "shared", sort = "sports", title = "Sports"),
            RssArticle(origin = "old", link = "other", sort = "news", title = "Other news"),
        )

        saveRss("target")

        assertNull(database.rssSourceDao.getByKey("old"))
        assertEquals("New", database.rssSourceDao.getByKey("target")?.sourceName)
        assertEquals("Target star", stars.get("target", "shared")?.title)
        assertEquals("Other star", stars.get("target", "other")?.title)
        assertNull(stars.get("old", "shared"))
        assertNull(stars.get("old", "other"))
        assertEquals("Target article", articles.get("target", "shared", "news")?.title)
        assertEquals("Sports", articles.get("target", "shared", "sports")?.title)
        assertEquals("Other news", articles.get("target", "other", "news")?.title)
        assertNull(articles.getByLink("old", "shared"))
        assertNull(articles.getByLink("old", "other"))
    }

    @Test
    fun failedRssInsertAndLateMigrationRollBackAllTables() {
        database.rssSourceDao.insert(
            RssSource(sourceUrl = "old", sourceName = "Old"),
            RssSource(sourceUrl = "target", sourceName = "Target"),
        )
        database.rssStarDao.insert(RssStar(origin = "old", link = "star"))
        database.rssArticleDao.insert(RssArticle(origin = "old", link = "article"))
        database.rssReadRecordDao.insertRecord(RssReadRecord(origin = "old", record = "article"))
        database.cacheDao.insert(Cache("sourceVariable_old", "variable"))
        val sql = database.openHelper.writableDatabase
        for (event in listOf("INSERT ON rssSources", "UPDATE OF origin ON rssReadRecords")) {
            sql.execSQL("CREATE TRIGGER fail_rss BEFORE $event BEGIN SELECT RAISE(ABORT, 'fail'); END")
            assertThrows(SQLiteException::class.java) { saveRss("target") }
            assertEquals("Old", database.rssSourceDao.getByKey("old")?.sourceName)
            assertEquals("Target", database.rssSourceDao.getByKey("target")?.sourceName)
            assertEquals("old", database.rssStarDao.get("old", "star")?.origin)
            assertEquals("old", database.rssArticleDao.getByLink("old", "article")?.origin)
            assertEquals("old", database.rssReadRecordDao.getRecord("article", "old")?.origin)
            assertEquals("variable", database.cacheDao.get("sourceVariable_old")?.value)
            assertNull(database.sourceRecycleBinDao.getById(1))
            sql.execSQL("DROP TRIGGER fail_rss")
        }

        saveRss("target")
        assertNull(database.rssSourceDao.getByKey("old"))
        assertEquals("New", database.rssSourceDao.getByKey("target")?.sourceName)
        assertEquals("target", database.rssStarDao.get("target", "star")?.origin)
        assertEquals("target", database.rssArticleDao.getByLink("target", "article")?.origin)
        assertEquals("target", database.rssReadRecordDao.getRecord("article", "target")?.origin)
        assertNull(database.cacheDao.get("sourceVariable_old"))
        assertEquals("Target", database.sourceRecycleBinDao.getById(1)?.name)
        assertNull(database.sourceRecycleBinDao.getById(2))
    }
}
