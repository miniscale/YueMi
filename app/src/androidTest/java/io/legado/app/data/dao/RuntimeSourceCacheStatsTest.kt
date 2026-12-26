package io.legado.app.data.dao

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.data.AppDatabase
import io.legado.app.data.entities.Cache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RuntimeSourceCacheStatsTest {
    @Test
    fun deleteSourceVariablesMatchesLiteralSourceAndSeparators() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val dao = db.cacheDao
            val source = "https://example.org/a_b%20c"
            val target = listOf(
                Cache("v_${source}_token"), Cache("v_${source}_page_count"),
                Cache("userInfo_$source"), Cache("loginHeader_$source"),
                Cache("sourceVariable_$source"), Cache("infoMap_$source")
            )
            val unrelated = listOf(
                Cache("v_${source}2_token"), Cache("vX${source}_token"),
                Cache("v_https://example.org/aXb%20c_token"),
                Cache("v_https://example.org/a_bX20c_token"),
                Cache("v_https://example.org/A_b%20c_token"),
                Cache("sourceVariable_${source}2")
            )
            dao.insert(*(target + unrelated).toTypedArray())

            dao.deleteSourceVariables(source)

            target.forEach { assertNull(it.key, dao.get(it.key)) }
            unrelated.forEach { assertEquals(it, dao.get(it.key)) }
        } finally {
            db.close()
        }
    }

    @Test
    fun countsUtf8BytesAndDeletesOnlyRowsWithLiteralPrefixesIncludingExpiredRows() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val dao = db.cacheDao
            val prefixes = listOf("v_", "userInfo_", "loginHeader_", "sourceVariable_", "infoMap_")
            assertTrue(dao.getRuntimeSourceCacheStats(prefixes).isEmpty())
            val unrelated = listOf(
                Cache("V_no"), Cache("vXno"), Cache("video"), Cache("v"), Cache("userinfo_no"),
                Cache("loginHeaderX"), Cache("sourcevariable_no"), Cache("other_infoMap_")
            )
            dao.insert(*unrelated.toTypedArray())
            assertTrue(dao.getRuntimeSourceCacheStats(prefixes).isEmpty())

            val rows = listOf(
                Cache("v_", null, 1L),
                Cache("v_userInfo_书", "文\u0000📚"),
                Cache("userInfo_v_", "", Long.MAX_VALUE),
                Cache("loginHeader_é", "中文"),
                Cache("sourceVariable_猫", null),
                Cache("infoMap_😀", "x".repeat(3 * 1024 * 1024))
            )
            dao.insert(*rows.toTypedArray())

            val actual = dao.getRuntimeSourceCacheStats(prefixes)
            assertEquals(prefixes.size, actual.size)
            assertEquals(rows.size, actual.sumOf { it.itemCount })
            for (prefix in prefixes) {
                val expected = rows.filter { it.key.startsWith(prefix) }
                val stat = actual.single { it.prefix == prefix }
                assertEquals(expected.size, stat.itemCount)
                val expectedBytes = expected.sumOf { cache ->
                    cache.key.toByteArray().size.toLong() +
                        (cache.value?.toByteArray()?.size ?: 0) + Long.SIZE_BYTES
                }
                assertEquals(expectedBytes, stat.totalBytes)
            }

            dao.deleteAllRuntimeSourceCaches()
            assertTrue(dao.getRuntimeSourceCacheStats(prefixes).isEmpty())
            unrelated.forEach { assertEquals(it, dao.get(it.key)) }
        } finally {
            db.close()
        }
    }
}
