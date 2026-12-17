package io.legado.app.data.dao

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.data.AppDatabase
import io.legado.app.data.entities.readRecord.ReadRecordDetail
import io.legado.app.data.repository.ReadRecordRepository
import io.legado.app.domain.model.ReadDetailCursor
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** 真 Room 查询验证复合游标、完整日统计和全选范围，避免 Fake 与 SQL 错得一致。 */
@RunWith(AndroidJUnit4::class)
class ReadDetailPagingTest {
    @Test
    fun equalTimeBoundariesAndFilteredTotalsKeepEveryIdentity() = runTest {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val dao = db.readRecordDao
            val rows = (0 until 137).map { index ->
                ReadRecordDetail("device-${index % 3}", "book-${index % 5}", "author-$index",
                    if (index < 101) "2026-12-17" else "2026-12-16", 100L)
            }
            dao.insertAllDetails(rows)
            val repository = ReadRecordRepository(dao) { "device" }
            val first = repository.loadDetailsPage("", null, null, 50)
            assertEquals(50, first.rows.size)
            assertEquals(10_100L, first.dayTotals["2026-12-17"])
            val seen = mutableListOf<ReadDetailCursor>()
            var cursor: ReadDetailCursor? = null
            do {
                val page = repository.loadDetailsPage("", null, cursor, 50)
                seen += page.rows.map { it.cursor }
                cursor = page.rows.lastOrNull()?.cursor
            } while (page.rows.size == 50)
            assertEquals(137, seen.size)
            assertEquals(137, seen.toSet().size)
            val expected = rows.sortedWith(compareByDescending<ReadRecordDetail> { it.date }
                .thenByDescending { it.readTime }.thenByDescending { it.deviceId }
                .thenByDescending { it.bookName }.thenByDescending { it.bookAuthor })
            assertEquals(expected.map { ReadDetailCursor(it.date, it.readTime, it.deviceId, it.bookName, it.bookAuthor) }, seen)
            val filtered = repository.loadDetailsPage("book-1", "2026-12-17", null, 3)
            val matches = rows.filter { it.bookName == "book-1" && it.date == "2026-12-17" }
            assertEquals(3, filtered.rows.size)
            assertEquals(matches.size * 100L, filtered.dayTotals["2026-12-17"])
            assertEquals(matches.size, repository.getDetailSelection("book-1", "2026-12-17").size)
            assertTrue(repository.loadDetailsPage("absent", null, null, 50).rows.isEmpty())
        } finally {
            db.close()
        }
    }
}
