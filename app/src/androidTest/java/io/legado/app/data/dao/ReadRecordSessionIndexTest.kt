package io.legado.app.data.dao

import android.database.sqlite.SQLiteException
import android.util.Log
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.data.AppDatabase
import io.legado.app.data.DatabaseMigrations
import io.legado.app.data.entities.readRecord.ReadRecordSession
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 核对新建库/升级库索引，以及时间线过滤、跨日和严格时间游标契约。 */
@RunWith(AndroidJUnit4::class)
class ReadRecordSessionIndexTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun migration103To104PreservesRowsAndMatchesFreshIndexes() {
        val name = "read-session-index-migration"
        context.deleteDatabase(name)
        try {
            createVersion103Database(name)
            Room.databaseBuilder(context, AppDatabase::class.java, name)
                .addMigrations(*DatabaseMigrations.migrations)
                .allowMainThreadQueries()
                .build().withDatabase { upgraded ->
                    // 打开文件库触发真实迁移及 Room 生成的完整 schema 校验，不使用破坏性降级。
                    val migrated = upgraded.openHelper.writableDatabase
                    assertEquals(104, migrated.version)
                    Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build().withDatabase { fresh ->
                        assertEquals(indexDefinitions(fresh.openHelper.writableDatabase), indexDefinitions(migrated))
                    }
                    migrated.query("SELECT * FROM readRecordSession WHERE id = 7").use {
                        assertTrue(it.moveToFirst())
                        assertEquals("chapter", it.getString(it.getColumnIndexOrThrow("durChapterTitle")))
                        assertEquals(300L, it.getLong(it.getColumnIndexOrThrow("words")))
                    }
                }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun freshIndexesPreserveFiltersCursorAndWrites() = runBlocking {
        Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build().withDatabase { db ->
            val dao = db.readRecordDao
            // 每两条同时间戳，并覆盖多个本地日期；不改变现有严格小于游标的含义。
            val rows = (1..256).map { i ->
                ReadRecordSession(
                    id = i.toLong(), deviceId = "device", bookName = "book-${i % 5}",
                    bookAuthor = "author-${i % 3}", startTime = 1735689600000L + (i / 2) * 3600000L,
                    endTime = 1735689630000L + (i / 2) * 3600000L, words = i.toLong()
                )
            }
            dao.insertAllSessions(rows)
            val sqlite = db.openHelper.writableDatabase
            val definitions = indexDefinitions(sqlite)
            assertEquals(2, definitions.size)
            assertTrue(definitions.any { it.contains("`startTime` DESC") })
            val date = sqlite.query("SELECT date(${rows[90].startTime} / 1000, 'unixepoch', 'localtime')").use {
                assertTrue(it.moveToFirst())
                it.getString(0)
            }
            val cases = listOf(
                Triple("", null, null), Triple("book-2", null, null), Triple("author-1", null, null),
                Triple("", date, null), Triple("book-2", date, null),
                Triple("", null, rows[128].startTime), Triple("no-match", null, null),
                Triple("book-_", null, null), Triple("", "1900-01-01", null)
            )
            for ((query, day, before) in cases) {
                val args = arrayOf<Any?>(query, query, query, day, day, before, before, 50)
                val expected = sqlite.query(BASELINE_QUERY, args).use { cursor ->
                    buildList { while (cursor.moveToNext()) add(cursor.getLong(0)) }
                }
                assertEquals(expected, dao.getFilteredSessionsBefore(query, day, before, 50).map { it.id })
                val plan = explainPlan(sqlite, BASELINE_QUERY.replace("SELECT id", "SELECT *").replace(" NOT INDEXED", ""), args)
                if (plan != null) assertFalse(plan.any { it.contains("TEMP B-TREE") })
            }
            val first = dao.getFilteredSessionsBefore("", null, null, 50)
            val next = dao.getFilteredSessionsBefore("", null, first.last().startTime, 50)
            assertEquals(50, first.size)
            assertEquals(50, next.size)
            assertTrue(next.all { it.startTime < first.last().startTime })
            val book = rows.filter { it.bookName == "book-2" && it.bookAuthor == "author-1" }
                .sortedByDescending { it.startTime }
            assertEquals(book, dao.getSessionsByBookFlow("device", "book-2", "author-1").first())
            val updated = rows.first().copy(endTime = 9999, words = 4321)
            dao.updateSession(updated)
            assertEquals(updated, dao.getSessionExact("device", updated.bookName, updated.bookAuthor, updated.startTime, 9999, 4321))
            dao.insertSession(updated.copy(words = 1234))
            assertEquals(256, dao.getSessionsCount())
            assertEquals(1234L, dao.getAllSessionsList().first { it.id == updated.id }.words)
        }
    }

    @Test
    fun measureDeviceQueryAndWriteCosts() = runBlocking {
        Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build().withDatabase { db ->
            val sqlite = db.openHelper.writableDatabase
            val dao = db.readRecordDao
            val rows = (1..50_000).map { i ->
                ReadRecordSession(
                    id = i.toLong(), deviceId = "device", bookName = "book-${i % 100}",
                    bookAuthor = "author-${i % 17}", startTime = 1735689600000L + (i / 2) * 60_000L,
                    endTime = 1735689630000L + (i / 2) * 60_000L, words = i.toLong()
                )
            }
            val cases = listOf(
                Triple("", null, null), Triple("book-42", null, null),
                Triple("", "2025-01-05", null), Triple("book-42", "2025-01-05", null),
                Triple("", null, rows[25_000].startTime), Triple("no-match", null, null)
            )
            val expected = mutableListOf<List<Long>>()
            sqlite.execSQL("DROP INDEX index_readRecordSession_startTime")
            sqlite.execSQL("DROP INDEX index_readRecordSession_deviceId_bookName_bookAuthor_startTime")
            for (indexed in listOf(false, true)) {
                if (indexed) {
                    dao.clearSessions()
                    DatabaseMigrations.migrations.single { it.startVersion == 103 && it.endVersion == 104 }.migrate(sqlite)
                }
                val insertStart = System.nanoTime()
                dao.insertAllSessions(rows)
                val insertMs = (System.nanoTime() - insertStart) / 1_000_000.0
                val updateStart = System.nanoTime()
                db.runInTransaction {
                    sqlite.compileStatement("UPDATE readRecordSession SET endTime = endTime + 1, words = words + 1 WHERE id = ?").use { statement ->
                        for (id in 1..10_000) {
                            statement.bindLong(1, id.toLong())
                            statement.executeUpdateDelete()
                        }
                    }
                }
                val updateMs = (System.nanoTime() - updateStart) / 1_000_000.0
                val replaceStart = System.nanoTime()
                dao.insertAllSessions(rows.take(1000))
                val replaceMs = (System.nanoTime() - replaceStart) / 1_000_000.0
                Log.i(TAG, "indexed=$indexed rows=50000 insertMs=$insertMs columnUpdate10000Ms=$updateMs replace1000Ms=$replaceMs")
                cases.forEachIndexed { index, (query, date, before) ->
                    val actual = dao.getFilteredSessionsBefore(query, date, before, 50).map { it.id }
                    if (indexed) assertEquals(expected[index], actual) else expected.add(actual)
                    repeat(3) { dao.getFilteredSessionsBefore(query, date, before, 50) }
                    val times = (1..20).map {
                        val start = System.nanoTime()
                        dao.getFilteredSessionsBefore(query, date, before, 50)
                        (System.nanoTime() - start) / 1_000_000.0
                    }.sorted()
                    val plan = explainPlan(
                        sqlite, BASELINE_QUERY.replace("SELECT id", "SELECT *").replace(" NOT INDEXED", ""),
                        arrayOf<Any?>(query, query, query, date, date, before, before, 50)
                    )
                    if (indexed && plan != null) assertFalse(plan.any { it.contains("TEMP B-TREE") })
                    Log.i(TAG, "indexed=$indexed case=$index query=$query date=$date before=$before plan=${plan ?: "unavailable"} p50=${times[9]}ms p95=${times[18]}ms")
                }
                val bookIds = dao.getSessionsByBookFlow("device", "book-42", "author-8").first().map { it.id }
                if (indexed) assertEquals(expected.last(), bookIds) else expected.add(bookIds)
                repeat(3) { dao.getSessionsByBookFlow("device", "book-42", "author-8").first() }
                val bookTimes = (1..20).map {
                    val start = System.nanoTime()
                    dao.getSessionsByBookFlow("device", "book-42", "author-8").first()
                    (System.nanoTime() - start) / 1_000_000.0
                }.sorted()
                val bookPlan = explainPlan(
                    sqlite, "SELECT * FROM readRecordSession " +
                        "WHERE deviceId = ? AND bookName = ? AND bookAuthor = ? ORDER BY startTime DESC",
                    arrayOf<Any?>("device", "book-42", "author-8")
                )
                if (indexed && bookPlan != null) assertTrue(bookPlan.any { it.contains("index_readRecordSession_deviceId_bookName_bookAuthor_startTime") })
                Log.i(TAG, "indexed=$indexed case=bookFlow plan=${bookPlan ?: "unavailable"} p50=${bookTimes[9]}ms p95=${bookTimes[18]}ms")
            }
        }
    }

    /** 从导出的完整旧 schema 建库，避免仪器包的序列化器 ABI 影响迁移验证。 */
    private fun createVersion103Database(name: String) {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val schema = assets.open("${AppDatabase::class.java.canonicalName}/103.json")
            .bufferedReader().use { JSONObject(it.readText()).getJSONObject("database") }
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(name)
            .callback(object : SupportSQLiteOpenHelper.Callback(103) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    val entities = schema.getJSONArray("entities")
                    for (i in 0 until entities.length()) {
                        val entity = entities.getJSONObject(i)
                        val table = entity.getString("tableName")
                        db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                        val indexes = entity.optJSONArray("indices")
                        if (indexes != null) for (j in 0 until indexes.length()) {
                            db.execSQL(indexes.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
                        }
                    }
                    val views = schema.getJSONArray("views")
                    for (i in 0 until views.length()) {
                        val view = views.getJSONObject(i)
                        db.execSQL(view.getString("createSql").replace("\${VIEW_NAME}", view.getString("viewName")))
                    }
                    val setup = schema.getJSONArray("setupQueries")
                    for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                    error("旧版测试库不应自行升级：$oldVersion → $newVersion")
                }
            }).build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        try {
            val db = helper.writableDatabase
            assertEquals(103, db.version)
            db.execSQL("INSERT INTO readRecordSession VALUES (7, 'device', 'book', 'author', 1000, 2000, 300, 'chapter')")
        } finally {
            helper.close()
        }
    }

    /** 仅计划诊断使用字面量；设备已复现的 SQLITE_ROW 表示计划不可用，不代表计划断言通过。 */
    private fun explainPlan(db: SupportSQLiteDatabase, sql: String, args: Array<Any?>): List<String>? {
        var index = 0
        val literalSql = sql.replace(Regex("\\?")) {
            when (val value = args[index++]) {
                null -> "NULL"
                is String -> "'${value.replace("'", "''")}'"
                is Long, is Int -> value.toString()
                else -> error("计划诊断不支持该参数类型")
            }
        }
        assertEquals(args.size, index)
        return try {
            db.query("EXPLAIN QUERY PLAN $literalSql").use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.getString(3)) }
            }.also { assertTrue("EXPLAIN 必须返回实际计划", it.isNotEmpty()) }
        } catch (e: SQLiteException) {
            if (e.message?.contains("Sqlite code 100 SQLITE_ROW") != true) throw e
            // 仅降级这台设备已复现的诊断失败；真实查询、结果及计时不进入此分支。
            Log.w(TAG, "EXPLAIN unavailable: framework SQLITE_ROW; plan assertions not evaluated", e)
            null
        }
    }

    // 当前 RoomDatabase 未实现 Closeable，显式保证断言失败时也关闭隔离测试库。
    private inline fun <T> AppDatabase.withDatabase(block: (AppDatabase) -> T): T =
        try {
            block(this)
        } finally {
            close()
        }

    private fun indexDefinitions(db: SupportSQLiteDatabase): List<String> =
        db.query("SELECT sql FROM sqlite_master WHERE type = 'index' AND tbl_name = 'readRecordSession' ORDER BY name").use {
            buildList { while (it.moveToNext()) add(it.getString(0)) }
        }

    private companion object {
        const val TAG = "AppTag.ReadRecordSessionIndex"

        // 保留旧查询作为无索引基准，独立对照真实 DAO 的返回值。
        const val BASELINE_QUERY = "SELECT id FROM readRecordSession NOT INDEXED " +
            "WHERE (? = '' OR bookName LIKE '%' || ? || '%' OR bookAuthor LIKE '%' || ? || '%') " +
            "AND (? IS NULL OR date(startTime / 1000, 'unixepoch', 'localtime') = ?) " +
            "AND (? IS NULL OR startTime < ?) ORDER BY startTime DESC LIMIT ?"
    }
}
