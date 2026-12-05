package io.legado.app.data.dao

import android.database.sqlite.SQLiteException
import android.util.Log
import kotlin.system.measureNanoTime
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.data.AppDatabase
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.RssSource
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 验证控制器复用的 vararg 插入具有整批提交与同键后值覆盖语义。 */
@RunWith(AndroidJUnit4::class)
class BatchSourceTransactionTest {
    private lateinit var database: AppDatabase

    @Before fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java,
        ).build()
    }

    @After fun tearDown() = database.close()

    /** 保留旧逐条入口作为设备量尺；耗时只记录，不设置依赖设备速度的阈值。 */
    @Test fun measureOneHundredAndThousandRows() {
        for (size in listOf(1, 100, 1000)) {
            val books = Array(size) { BookSource(bookSourceUrl = "book-$it", bookSourceName = "book-$it") }
            val sources = Array(size) { RssSource(sourceUrl = "rss-$it", sourceName = "rss-$it") }
            database.openHelper.writableDatabase.execSQL("DELETE FROM book_sources")
            database.openHelper.writableDatabase.execSQL("DELETE FROM rssSources")
            val oldBooks = measureNanoTime { books.forEach { database.bookSourceDao.insert(it) } }
            val oldRss = measureNanoTime { sources.forEach { database.rssSourceDao.insert(it) } }
            val expectedBooks = database.bookSourceDao.all.map { it.bookSourceUrl }.toSet()
            val expectedRss = database.rssSourceDao.all.map { it.sourceUrl }.toSet()
            database.openHelper.writableDatabase.execSQL("DELETE FROM book_sources")
            database.openHelper.writableDatabase.execSQL("DELETE FROM rssSources")
            val newBooks = measureNanoTime { database.bookSourceDao.insert(*books) }
            val newRss = measureNanoTime { database.rssSourceDao.insert(*sources) }
            assertEquals(expectedBooks, database.bookSourceDao.all.map { it.bookSourceUrl }.toSet())
            assertEquals(expectedRss, database.rssSourceDao.all.map { it.sourceUrl }.toSet())
            Log.i("AppTag.BatchSourceTransaction", "rows=$size DAO calls=$size->1 bookNs=$oldBooks->$newBooks rssNs=$oldRss->$newRss")
        }
    }

    @Test fun duplicateKeysKeepLastValue() {
        database.bookSourceDao.insert(
            BookSource(bookSourceUrl = "same", bookSourceName = "first"),
            BookSource(bookSourceUrl = "same", bookSourceName = "last"),
        )
        database.rssSourceDao.insert(
            RssSource(sourceUrl = "same", sourceName = "first"),
            RssSource(sourceUrl = "same", sourceName = "last"),
        )
        assertEquals("last", database.bookSourceDao.getBookSource("same")?.bookSourceName)
        assertEquals("last", database.rssSourceDao.getByKey("same")?.sourceName)
    }

    @Test fun failedBookRowRollsBackEarlierReplacementAndInsert() {
        database.bookSourceDao.insert(BookSource(bookSourceUrl = "existing", bookSourceName = "original"))
        database.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER fail_book BEFORE INSERT ON book_sources WHEN NEW.bookSourceUrl = 'fail' BEGIN SELECT RAISE(ABORT, 'injected failure'); END",
        )
        assertThrows(SQLiteException::class.java) {
            database.bookSourceDao.insert(
                BookSource(bookSourceUrl = "existing", bookSourceName = "replacement"),
                BookSource(bookSourceUrl = "new", bookSourceName = "new"),
                BookSource(bookSourceUrl = "fail", bookSourceName = "fail"),
            )
        }
        assertEquals("original", database.bookSourceDao.getBookSource("existing")?.bookSourceName)
        assertNull(database.bookSourceDao.getBookSource("new"))
    }

    @Test fun failedRssRowRollsBackEarlierReplacementAndInsert() {
        database.rssSourceDao.insert(RssSource(sourceUrl = "existing", sourceName = "original"))
        database.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER fail_rss BEFORE INSERT ON rssSources WHEN NEW.sourceUrl = 'fail' BEGIN SELECT RAISE(ABORT, 'injected failure'); END",
        )
        assertThrows(SQLiteException::class.java) {
            database.rssSourceDao.insert(
                RssSource(sourceUrl = "existing", sourceName = "replacement"),
                RssSource(sourceUrl = "new", sourceName = "new"),
                RssSource(sourceUrl = "fail", sourceName = "fail"),
            )
        }
        assertEquals("original", database.rssSourceDao.getByKey("existing")?.sourceName)
        assertNull(database.rssSourceDao.getByKey("new"))
    }
}
