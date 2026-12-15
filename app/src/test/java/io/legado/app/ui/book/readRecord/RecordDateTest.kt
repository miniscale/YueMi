package io.legado.app.ui.book.readRecord

import java.time.ZonedDateTime
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class RecordDateTest {
    @Test fun midnightAndResume() = runTest {
        val start = ZonedDateTime.parse("2026-05-31T23:59:59+08:00")
        val days = recordDays { start.plusSeconds(testScheduler.currentTime / 1000) }.take(2).toList()
        assertEquals(listOf(start.toLocalDate(), start.toLocalDate().plusDays(1)), days)
        assertEquals(start.toLocalDate().plusDays(3), recordDays { start.plusDays(3) }.take(1).toList().single())
    }
}
