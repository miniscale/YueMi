package io.legado.app.ui.book.readRecord.components

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HeatmapCalendarTest {
    @Test
    fun `calendar covers every day with complete Monday to Sunday weeks`() {
        for (year in 2000..2030) {
            for (month in 1..12) {
                val yearMonth = YearMonth.of(year, month)
                val weeks = monthCalendarWeeks(yearMonth)
                val days = weeks.flatten()
                assertTrue(weeks.all { it.size == 7 })
                assertEquals(DayOfWeek.MONDAY, days.first().dayOfWeek)
                assertEquals(DayOfWeek.SUNDAY, days.last().dayOfWeek)
                assertTrue(days.contains(yearMonth.atDay(1)))
                assertTrue(days.contains(yearMonth.atEndOfMonth()))
                assertTrue(days.zipWithNext().all { (a, b) -> a.plusDays(1) == b })
            }
        }
    }

    @Test
    fun `period boundaries cover leap years and weeks across years`() {
        assertEquals(LocalDate.of(2024, 2, 1) to LocalDate.of(2024, 2, 29),
            HeatmapPeriod.MONTH.rangeOf(LocalDate.of(2024, 2, 15)))
        assertEquals(LocalDate.of(2025, 12, 29) to LocalDate.of(2026, 1, 4),
            HeatmapPeriod.WEEK.rangeOf(LocalDate.of(2026, 1, 1)))
        assertEquals(LocalDate.of(2024, 1, 1) to LocalDate.of(2024, 12, 31),
            HeatmapPeriod.YEAR.rangeOf(LocalDate.of(2024, 2, 29)))
    }
}
