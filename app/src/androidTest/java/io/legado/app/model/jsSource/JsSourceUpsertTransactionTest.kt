package io.legado.app.model.jsSource

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.data.AppDatabase
import io.legado.app.data.entities.BookSource
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 验证 JS 提取期间书源被并发修改、删除或占用目标地址时的事务提交语义。 */
@RunWith(AndroidJUnit4::class)
class JsSourceUpsertTransactionTest {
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

    private fun commit(source: BookSource, openedUrl: String?) =
        JsSourceUpsert.commitExtracted(source, openedUrl, database) {}

    @Test
    fun preservesLatestUserStateAfterExtraction() {
        database.bookSourceDao.insert(
            BookSource(bookSourceUrl = "source", bookSourceName = "Before", enabled = true),
        )
        // 模拟脚本提取期间其他入口提交的更改。
        database.bookSourceDao.insert(
            BookSource(
                bookSourceUrl = "source",
                bookSourceName = "Concurrent edit",
                enabled = false,
                enabledExplore = false,
                bookSourceGroup = "新分组",
                customOrder = 42,
                weight = 7,
                respondTime = 1234,
            ),
        )

        val result = commit(BookSource(bookSourceUrl = "source", bookSourceName = "Extracted"), "source")

        assertTrue(result.changed)
        assertEquals("Extracted", result.source.bookSourceName)
        assertFalse(result.source.enabled)
        assertFalse(result.source.enabledExplore)
        assertEquals("新分组", result.source.bookSourceGroup)
        assertEquals(42, result.source.customOrder)
        assertEquals(7, result.source.weight)
        assertEquals(1234L, result.source.respondTime)
        assertEquals(result.source, database.bookSourceDao.getBookSource("source"))
    }

    @Test
    fun deletionDuringExtractionDoesNotResurrectOpenedSource() {
        database.bookSourceDao.insert(BookSource(bookSourceUrl = "source", bookSourceName = "Before"))
        database.bookSourceDao.delete("source")

        assertThrows(IllegalArgumentException::class.java) {
            commit(BookSource(bookSourceUrl = "source", bookSourceName = "Extracted"), "source")
        }
        assertNull(database.bookSourceDao.getBookSource("source"))
    }

    @Test
    fun targetCreatedDuringExtractionRejectsMigrationWithoutChangingEitherSource() {
        database.bookSourceDao.insert(BookSource(bookSourceUrl = "source", bookSourceName = "Original"))
        database.bookSourceDao.insert(BookSource(bookSourceUrl = "target", bookSourceName = "Concurrent target"))

        assertThrows(IllegalArgumentException::class.java) {
            commit(BookSource(bookSourceUrl = "target", bookSourceName = "Extracted"), "source")
        }
        assertEquals("Original", database.bookSourceDao.getBookSource("source")?.bookSourceName)
        assertEquals("Concurrent target", database.bookSourceDao.getBookSource("target")?.bookSourceName)
    }
}
