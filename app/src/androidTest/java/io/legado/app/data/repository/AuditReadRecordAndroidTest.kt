package io.legado.app.data.repository

import android.util.Log
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.data.AppDatabase
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.readRecord.ReadRecord
import io.legado.app.data.entities.readRecord.ReadRecordSession
import io.legado.app.domain.model.ReadRecordBookKey
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Collections
import java.util.concurrent.Executor

/** 只使用独立内存库，验证真实生成DAO的分页、事务回滚及元数据SQL数量。 */
@RunWith(AndroidJUnit4::class)
class AuditReadRecordAndroidTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun compositeCursorKeepsEveryEqualTimestampRow(): Unit = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val dao = db.readRecordDao
            val rows = (1..127).map { ReadRecordSession(id = it.toLong(), deviceId = "audit", bookName = "book", bookAuthor = "author", startTime = 1735689600000L, endTime = 1735689601000L, words = 1) }
            dao.insertAllSessions(rows)
            val seen = mutableListOf<Long>()
            var timestamp: Long? = null
            var id: Long? = null
            val sizes = mutableListOf<Int>()
            do {
                val page = dao.getFilteredSessionsBefore("", null, timestamp, 50, id)
                sizes.add(page.size)
                seen.addAll(page.map { it.id })
                page.lastOrNull()?.let { timestamp = it.startTime; id = it.id }
            } while (page.isNotEmpty())
            assertEquals(listOf(50, 50, 27, 0), sizes)
            assertEquals((127L downTo 1L).toList(), seen)
            Log.i(TAG, "cursor PASS sizes=$sizes unique=${seen.toSet().size}")
        } finally { db.close() }
    }

    @Test
    fun deleteRebuildRollsBackWhenStatisticsWriteFails(): Unit = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val dao = db.readRecordDao
            val a = ReadRecordSession(id = 1, deviceId = "audit", bookName = "book", bookAuthor = "author", startTime = 1735689600000L, endTime = 1735689601000L, words = 10)
            val b = a.copy(id = 2, startTime = a.startTime + 2000, endTime = a.endTime + 2000, words = 20)
            val other = a.copy(id = 3, deviceId = "other")
            dao.insertAllSessions(listOf(a, b, other))
            dao.insert(ReadRecord(deviceId = "audit", bookName = "book", bookAuthor = "author", readTime = 2000, lastRead = b.endTime))
            db.openHelper.writableDatabase.execSQL("CREATE TRIGGER audit_fail_detail BEFORE INSERT ON readRecordDetail BEGIN SELECT RAISE(ABORT, 'audit forced statistics failure'); END")
            val failure = runCatching { dao.deleteSessionsAndRebuild(listOf(1, 1, -1)) }.exceptionOrNull()
            assertNotNull(failure)
            assertTrue(generateSequence(failure) { it.cause }.any { it.message.orEmpty().contains("audit forced statistics failure") })
            assertEquals(setOf(1L, 2L, 3L), dao.getAllSessionsList().map { it.id }.toSet())
            assertEquals(2000L, dao.getReadRecord("audit", "book", "author")?.readTime)
            db.openHelper.writableDatabase.execSQL("DROP TRIGGER audit_fail_detail")
            dao.deleteSessionsAndRebuild(listOf(1, 1, -1))
            assertEquals(setOf(2L, 3L), dao.getAllSessionsList().map { it.id }.toSet())
            assertEquals(1000L, dao.getReadRecord("audit", "book", "author")?.readTime)
            dao.deleteSessionsAndRebuild(listOf(2))
            assertNull(dao.getReadRecord("audit", "book", "author"))
            assertEquals(listOf(3L), dao.getAllSessionsList().map { it.id })
            Log.i(TAG, "delete PASS real Room rollback, exact members, statistics rebuild and other device preserved")
        } finally { db.close() }
    }

    @Test
    fun fiftyMetadataRowsUseOneRealBookSelectAfterPrepare(): Unit = runBlocking {
        val queries = Collections.synchronizedList(mutableListOf<String>())
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .setQueryCallback(object : RoomDatabase.QueryCallback {
                override fun onQuery(sqlQuery: String, bindArgs: List<Any?>) { queries.add(sqlQuery) }
            }, Executor { it.run() }).build()
        try {
            val books = (1..50).map { Book(bookUrl = "https://audit.invalid/$it", name = "audit-$it", author = "author-$it", durChapterTitle = "chapter-$it", coverUrl = "https://audit.invalid/cover-$it.png") }
            db.bookDao.insert(*books.toTypedArray())
            val repository = BookRepository(db.bookDao)
            val keys = books.map { ReadRecordBookKey(it.name, it.author) }
            queries.clear()
            repository.prepareReadRecordMetadata(keys)
            for ((index, key) in keys.withIndex()) {
                assertEquals("chapter-${index + 1}", repository.getBookDurChapterTitle(key.name, key.author))
                // 用户可能启用图集覆盖，封面按真实配置解析；章节仍严格核对每本书身份。
                assertFalse(repository.getBookCoverByNameAndAuthor(key.name, key.author).isNullOrBlank())
            }
            val selects = queries.toList().filter { it.trimStart().startsWith("SELECT", true) && Regex("\\bFROM\\s+[`\"]?books?[`\"]?\\b", RegexOption.IGNORE_CASE).containsMatchIn(it) }
            assertEquals("Actual SQL: ${queries.toList()}", 1, selects.size)
            Log.i(TAG, "metadata PASS fifty rows actualBookSelects=${selects.size} sql=$selects")
        } finally { db.close() }
    }

    @Test
    fun deletionUseCaseClearsCurrentSessionAndPreservesOtherRealBookRow() {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val a = Book(bookUrl = "https://audit.invalid/delete-a", name = "a")
            val b = Book(bookUrl = "https://audit.invalid/delete-b", name = "b")
            db.bookDao.insert(a, b)
            var current: String? = a.bookUrl
            var cleared = 0
            val useCase = io.legado.app.domain.usecase.DeleteBookUseCase(
                BookDeletionRepository(db.bookDao), { current }, { current = null; cleared++ },
            )
            useCase.execute(b.bookUrl)
            assertEquals(a.bookUrl, current)
            assertEquals(0, cleared)
            assertNull(db.bookDao.getBook(b.bookUrl))
            assertNotNull(db.bookDao.getBook(a.bookUrl))
            useCase.execute(a.bookUrl)
            assertNull(current)
            assertEquals(1, cleared)
            assertNull(db.bookDao.getBook(a.bookUrl))
        } finally { db.close() }
    }

    companion object { private const val TAG = "AppTag.AuditReadRecordAndroidTest" }
}
