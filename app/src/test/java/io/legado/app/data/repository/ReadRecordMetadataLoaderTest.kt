package io.legado.app.data.repository

import io.legado.app.data.entities.Book
import io.legado.app.domain.model.ReadRecordBookKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ReadRecordMetadataLoaderTest {
    @Test
    fun fiftyBooksShareOneBatchAndCoversAreBoundedAndSingleFlight() = runTest {
        val keys = (1..50).map { ReadRecordBookKey("book-$it", "author") }
        var queries = 0
        var active = 0
        var peak = 0
        var searches = 0
        val release = CompletableDeferred<Unit>()
        val loader = ReadRecordMetadataLoader(
            readBooks = { requested ->
                queries++
                requested.associateWith { Book(name = it.name, author = it.author, durChapterTitle = "chapter") }
            },
            resolveCover = {
                searches++
                active++
                peak = maxOf(peak, active)
                release.await()
                active--
                "cover"
            },
        )
        loader.prepare(keys)
        val requests = keys.map { key -> async { loader.getCover(key) } }
        val duplicate = async { loader.getCover(keys.first()) }
        runCurrent()
        assertEquals(4, peak)
        assertEquals(1, queries)
        release.complete(Unit)
        requests.awaitAll()
        duplicate.await()
        assertEquals(50, searches)
        assertTrue(keys.all { loader.getChapterTitle(it) == "chapter" })
        assertEquals(1, queries)
    }

    @Test
    fun missingBooksAndNullCoversAreCachedUntilInvalidation() = runTest {
        val key = ReadRecordBookKey("missing", "author")
        var reads = 0
        var covers = 0
        var exists = false
        val loader = ReadRecordMetadataLoader(
            readBooks = { reads++; if (exists) mapOf(key to Book(durChapterTitle = "new")) else emptyMap() },
            resolveCover = { covers++; null },
        )
        assertEquals(null, loader.getChapterTitle(key))
        assertEquals(null, loader.getCover(key))
        assertEquals(null, loader.getCover(key))
        assertEquals(1, reads)
        assertEquals(1, covers)
        exists = true
        loader.invalidate()
        assertEquals("new", loader.getChapterTitle(key))
        assertEquals(2, reads)
    }
}
