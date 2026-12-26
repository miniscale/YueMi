package io.legado.app.help.storage

import io.legado.app.data.AppDatabase
import io.legado.app.data.appDb
import io.mockk.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class DbCacheFailureTest {
    @Test fun failureNeverBecomesEmpty() = runTest {
        val db = mockk<AppDatabase>(relaxed = true)
        val failure = IllegalStateException("db unavailable")
        fun assertFailure(actual: Throwable?) {
            assertEquals(failure.javaClass, actual?.javaClass)
            assertEquals(failure.message, actual?.message)
        }
        mockkStatic("io.legado.app.data.AppDatabaseKt")
        try {
            every { appDb } returns db
            every { db.cacheDao.deleteAllRuntimeSourceCaches() } throws failure
            every { db.cacheDao.deleteRuntimeSourceCachesByPrefix(any()) } throws failure
            every { db.cacheDao.getRuntimeSourceCacheStats(any()) } throws failure
            assertFailure(runCatching { StorageCalculator.clearDbCache() }.exceptionOrNull())
            assertFailure(runCatching { StorageCalculator.clearDbCacheByPrefix("test") }.exceptionOrNull())
            repeat(2) {
                assertFailure(runCatching { StorageCalculator.calculateDbCacheSummary() }.exceptionOrNull())
            }
        } finally { unmockkAll() }
    }
}
