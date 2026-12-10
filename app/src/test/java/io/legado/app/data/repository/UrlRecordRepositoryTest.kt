package io.legado.app.data.repository

import app.cash.turbine.test
import io.legado.app.data.dao.UrlRecordDao
import io.legado.app.data.entities.UrlRecord
import io.legado.app.domain.gateway.UrlRecordGateway
import io.legado.app.domain.model.UrlRecordCursor
import io.legado.app.domain.model.UrlRecordFilter
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class UrlRecordRepositoryTest {
    @Test fun filteredCursorAndTotalPreserveAllFields() = runTest {
        val dao = mockk<UrlRecordDao>()
        val record = UrlRecord(12, "https://a/book", "a", "POST", "source", "sourceUrl", 300, 503, 25, "body", "error")
        every { dao.flowFilterPage("a", "source", "POST", false, "book", 400, 99, 100) } returns flowOf(listOf(record))
        every { dao.countFiltered("a", "source", "POST", false, "book") } returns 2500
        UrlRecordRepository(dao).observePage(
            UrlRecordFilter("a", "source", "POST", false, "book"), UrlRecordCursor(400, 99)
        ).test {
            val page = awaitItem()
            assertEquals(2500, page.total)
            val entry = page.records.single()
            assertEquals(record.id, entry.id)
            assertEquals(record.url, entry.url)
            assertEquals(record.domain, entry.domain)
            assertEquals(record.method, entry.method)
            assertEquals(record.sourceName, entry.sourceName)
            assertEquals(record.sourceUrl, entry.sourceUrl)
            assertEquals(record.timestamp, entry.timestamp)
            assertEquals(record.responseCode, entry.responseCode)
            assertEquals(record.duration, entry.duration)
            assertEquals(record.requestBody, entry.requestBody)
            assertEquals(record.errorMsg, entry.errorMsg)
            awaitComplete()
        }
        verify(exactly = 1) { dao.countFiltered("a", "source", "POST", false, "book") }
        assertEquals(100, UrlRecordGateway.PAGE_SIZE)
    }

    @Test fun cancellingPageSubscriptionCancelsRepositoryUpstream() = runTest {
        val dao = mockk<UrlRecordDao>()
        val closed = CompletableDeferred<Unit>()
        every { dao.flowFilterPage(null, null, null, null, null, null, null, 100) } returns flow {
            try { emit(emptyList()); awaitCancellation() } finally { closed.complete(Unit) }
        }
        every { dao.countFiltered(null, null, null, null, null) } returns 0
        UrlRecordRepository(dao).observePage(UrlRecordFilter(), null).test {
            assertTrue(awaitItem().records.isEmpty())
            cancelAndIgnoreRemainingEvents()
        }
        closed.await()
        verify(exactly = 1) { dao.countFiltered(null, null, null, null, null) }
    }
}
