package io.legado.app.model.analyzeRule

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.data.AppDatabase
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.RssArticle
import io.legado.app.help.book.hasVariable
import io.legado.app.help.book.updateTo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** 使用独立数据库和唯一文件键，验证真实实体重新加载后不会恢复旧的短变量。 */
@RunWith(AndroidJUnit4::class)
class RuleVariablePersistenceTest {
    private lateinit var database: AppDatabase
    private val cleanup = arrayListOf<RuleDataInterface>()
    private val prefix = "rule-variable-test-${UUID.randomUUID()}"

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java
        ).build()
    }

    @After
    fun tearDown() {
        try {
            cleanup.forEach { it.putVariable(KEY, null) }
        } finally {
            database.close()
        }
    }

    @Test
    fun bookDeletionAndSizeTransitionsSurviveDatabaseReload() {
        assertRoundTrips(Book(bookUrl = "$prefix/book")) {
            database.bookDao.insert(it)
            requireNotNull(database.bookDao.getBook(it.bookUrl))
        }
    }

    @Test
    fun chapterDeletionAndSizeTransitionsSurviveDatabaseReload() {
        database.bookDao.insert(Book(bookUrl = "$prefix/book"))
        assertRoundTrips(BookChapter(bookUrl = "$prefix/book", url = "$prefix/chapter")) {
            database.bookChapterDao.insert(it)
            requireNotNull(database.bookChapterDao.getChapter(it.bookUrl, it.index))
        }
    }

    @Test
    fun rssDeletionAndSizeTransitionsSurviveDatabaseReload() {
        assertRoundTrips(RssArticle(origin = prefix, link = "$prefix/article")) {
            database.rssArticleDao.insert(it)
            requireNotNull(database.rssArticleDao.get(it.origin, it.link, it.sort))
        }
    }

    @Test
    fun sourceChangePreservesDestinationKeysAndAddsMissingKeys() {
        val old = Book(bookUrl = "$prefix/old")
        val target = Book(bookUrl = "$prefix/target")
        cleanup.addAll(listOf(old, target))
        old.putVariable(KEY, "old")
        old.putVariable("missing", "copied")
        target.putVariable(KEY, "destination")
        assertTrue(target.hasVariable(KEY))
        // ConcurrentHashMap.contains 会把这个值误当作键存在。
        target.putVariable("different-key", "value-only")
        assertFalse(target.hasVariable("value-only"))
        old.updateTo(target)
        database.bookDao.insert(target)
        val saved = requireNotNull(database.bookDao.getBook(target.bookUrl))
        assertEquals("destination", saved.getVariable(KEY))
        assertEquals("copied", saved.getVariable("missing"))

        target.putVariable(KEY, "x".repeat(10000))
        assertTrue(target.hasVariable(KEY))
        old.updateTo(target)
        database.bookDao.insert(target)
        assertEquals(
            "x".repeat(10000),
            requireNotNull(database.bookDao.getBook(target.bookUrl)).getVariable(KEY)
        )
    }

    private fun <T : RuleDataInterface> assertRoundTrips(initial: T, reload: (T) -> T) {
        cleanup.add(initial)
        initial.putVariable(KEY, "short")
        var entity = reload(initial)
        assertEquals("short", entity.getVariable(KEY))
        entity.putVariable(KEY, null)
        entity = reload(entity)
        assertEquals("", entity.getVariable(KEY))
        assertFalse(entity.variableMap.containsKey(KEY))

        entity.putVariable(KEY, "s".repeat(9999))
        entity = reload(entity)
        val large = "l".repeat(10000)
        entity.putVariable(KEY, large)
        entity = reload(entity)
        assertFalse(entity.variableMap.containsKey(KEY))
        assertEquals(large, entity.getVariable(KEY))
        entity.putVariable(KEY, "short-again")
        entity = reload(entity)
        assertEquals("short-again", entity.getVariable(KEY))
        assertEquals(null, entity.getBigVariable(KEY))

        entity.putVariable(KEY, large)
        entity = reload(entity)
        entity.putVariable(KEY, null)
        entity = reload(entity)
        assertEquals("", entity.getVariable(KEY))
        assertEquals(null, entity.getBigVariable(KEY))
    }

    private companion object {
        const val KEY = "regression-key"
    }
}
