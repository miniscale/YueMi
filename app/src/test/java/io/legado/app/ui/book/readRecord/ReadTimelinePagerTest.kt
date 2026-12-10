package io.legado.app.ui.book.readRecord

import io.legado.app.domain.model.ReadTimelineRecord
import io.legado.app.domain.model.ReadTimelinePager
import io.legado.app.domain.model.ReadTimelineQuery
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ReadTimelinePagerTest {
    @Test
    fun staleAppendCannotOverwriteNewQueryOrItsLoadingState() = runTest {
        val release = CompletableDeferred<Unit>()
        var appends = 0
        val pager = ReadTimelinePager(backgroundScope, 1, { query, cursor, _ ->
            if (query.query == "A" && cursor != null) {
                appends++
                withContext(NonCancellable) { release.await() }
                listOf(session(1))
            } else listOf(session(if (query.query == "A") 3 else 9))
        })
        pager.refresh(ReadTimelineQuery("A", null))
        runCurrent()
        pager.loadMore()
        pager.loadMore()
        runCurrent()
        assertEquals(1, appends)
        pager.refresh(ReadTimelineQuery("B", null))
        runCurrent()
        release.complete(Unit)
        runCurrent()
        assertEquals(listOf(9L), pager.state.value.sessions.map { it.id })
        assertFalse(pager.state.value.loading)
    }

    @Test
    fun invalidationOfSameQueryRejectsOldPageAndUsesCompositeCursor() = runTest {
        val release = CompletableDeferred<Unit>()
        var deleted = false
        val pager = ReadTimelinePager(backgroundScope, 1, { _, cursor, _ ->
            if (cursor == null) listOf(session(if (deleted) 8 else 7))
            else {
                assertEquals(100L, cursor.startTime)
                assertEquals(7L, cursor.id)
                withContext(NonCancellable) { release.await() }
                listOf(session(6))
            }
        })
        val query = ReadTimelineQuery("", null)
        pager.refresh(query)
        runCurrent()
        pager.loadMore()
        runCurrent()
        deleted = true
        pager.refresh(query)
        runCurrent()
        release.complete(Unit)
        runCurrent()
        assertEquals(listOf(8L), pager.state.value.sessions.map { it.id })
    }

    @Test
    fun failureReleasesReservationAndCanRetry() = runTest {
        var fail = true
        var errors = 0
        val pager = ReadTimelinePager(backgroundScope, 1, { _, _, _ ->
            if (fail) error("database failure")
            listOf(session(2))
        }, onError = { errors++ })
        pager.refresh(ReadTimelineQuery("", null))
        runCurrent()
        assertFalse(pager.state.value.loading)
        assertEquals(1, errors)
        fail = false
        pager.refresh(ReadTimelineQuery("", null))
        runCurrent()
        assertEquals(2L, pager.state.value.sessions.single().id)
    }

    @Test
    fun oldMetadataCompletionCannotReleaseNextPageReservation() = runTest {
        val metadataRelease = CompletableDeferred<Unit>()
        val pageRelease = CompletableDeferred<Unit>()
        var appends = 0
        val pager = ReadTimelinePager(backgroundScope, 1, { _, cursor, _ ->
            if (cursor == null) listOf(session(3)) else {
                appends++
                pageRelease.await()
                listOf(session(2))
            }
        }, onPage = { page, _ ->
            if (page.single().id == 3L) metadataRelease.await()
        })
        pager.refresh(ReadTimelineQuery("", null))
        runCurrent()
        pager.loadMore()
        runCurrent()
        assertTrue(pager.state.value.loading)
        metadataRelease.complete(Unit)
        runCurrent()
        assertTrue(pager.state.value.loading)
        pager.loadMore()
        runCurrent()
        assertEquals(1, appends)
        pageRelease.complete(Unit)
        runCurrent()
        assertFalse(pager.state.value.loading)
        assertEquals(listOf(3L, 2L), pager.state.value.sessions.map { it.id })
    }

    @Test
    fun metadataPreparationCompletesBeforePublishingRows() = runTest {
        val release = CompletableDeferred<Unit>()
        var prepared = false
        var coversStarted = false
        val pager = ReadTimelinePager(backgroundScope, 1, { _, _, _ -> listOf(session(3)) },
            onPrepare = { _, _ -> release.await(); prepared = true },
            onPage = { _, _ -> assertTrue(prepared); coversStarted = true },
        )
        pager.refresh(ReadTimelineQuery("", null))
        runCurrent()
        assertTrue(pager.state.value.loading)
        assertTrue(pager.state.value.sessions.isEmpty())
        assertFalse(coversStarted)
        release.complete(Unit)
        runCurrent()
        assertEquals(listOf(3L), pager.state.value.sessions.map { it.id })
        assertTrue(coversStarted)
    }

    @Test
    fun stalePreparationCannotPublishAndPreparationFailureCanRetry() = runTest {
        val release = CompletableDeferred<Unit>()
        var fail = true
        val pager = ReadTimelinePager(backgroundScope, 1, { query, _, _ ->
            listOf(session(if (query.query == "old") 3 else 9))
        }, onPrepare = { rows, _ ->
            if (rows.single().id == 3L) withContext(NonCancellable) { release.await() }
            else if (fail) error("metadata database failure")
        })
        pager.refresh(ReadTimelineQuery("old", null))
        runCurrent()
        pager.refresh(ReadTimelineQuery("new", null))
        runCurrent()
        assertNotNull(pager.state.value.error)
        assertTrue(pager.state.value.sessions.isEmpty())
        fail = false
        pager.refresh(ReadTimelineQuery("new", null))
        runCurrent()
        release.complete(Unit)
        runCurrent()
        assertEquals(listOf(9L), pager.state.value.sessions.map { it.id })
        assertFalse(pager.state.value.loading)
        assertNull(pager.state.value.error)
    }

    private fun session(id: Long) = ReadTimelineRecord(
        id = id, deviceId = "device", bookName = "book", bookAuthor = "author",
        startTime = 100, endTime = 200,
    )
}
