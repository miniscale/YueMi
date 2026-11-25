package io.legado.app.help

import io.legado.app.data.AppDatabase
import io.legado.app.data.appDb
import io.legado.app.data.dao.CacheDao
import io.legado.app.data.entities.Cache
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CacheManagerTest {

    private val dao = mockk<CacheDao>(relaxed = true)
    private val database = mockk<AppDatabase>()
    private val key = "cache-manager-expiry-test"

    @Before
    fun setUp() {
        mockkStatic("io.legado.app.data.AppDatabaseKt")
        every { appDb } returns database
        every { database.cacheDao } returns dao
        every { dao.get(key) } returns null
        CacheManager.deleteMemory(key)
    }

    @After
    fun tearDown() {
        CacheManager.deleteMemory(key)
        unmockkStatic("io.legado.app.data.AppDatabaseKt")
    }

    @Test
    fun expiredWritesCannotBeReadFromEitherMemoryInterface() {
        CacheManager.put(key, "expired", saveTime = -1)

        assertNull(CacheManager.getFromMemory(key))
        CacheManager.put(key, "expired", saveTime = -1)
        assertNull(WebCacheManager.getFromMemory(key))
        CacheManager.put(key, "expired", saveTime = -1)
        assertNull(CacheManager.get(key))
    }

    @Test
    fun longLivedDeadlineUsesLongArithmetic() {
        val entry = slot<Cache>()
        every { dao.insert(capture(entry)) } just Runs
        val before = System.currentTimeMillis()
        val seconds = 30 * 24 * 60 * 60

        CacheManager.put(key, "value", seconds)

        assertTrue(entry.captured.deadline >= before + seconds * 1_000L)
        assertEquals("value", CacheManager.get(key))
    }

    @Test
    fun diskRefillExposesTheOriginalValueRatherThanTheCacheEntry() {
        every { dao.get(key) } returns Cache(key, "disk", System.currentTimeMillis() + 60_000L)

        assertEquals("disk", CacheManager.get(key))
        assertEquals("disk", CacheManager.getFromMemory(key))
        assertEquals("disk", WebCacheManager.getFromMemory(key))
    }

    @Test
    fun memoryOnlyReplacementKeepsItsOriginalTypeAndNoDeadline() {
        CacheManager.put(key, "expired", saveTime = -1)
        CacheManager.putMemory(key, 42)

        assertEquals(42, CacheManager.getFromMemory(key))
        assertEquals(42, CacheManager.getInt(key))
        assertEquals("42", WebCacheManager.getFromMemory(key))
    }
}
