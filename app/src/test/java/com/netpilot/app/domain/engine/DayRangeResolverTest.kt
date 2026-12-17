package com.netpilot.app.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class DayRangeResolverTest {

    private val utc = ZoneId.of("UTC")

    private fun ms(date: LocalDate, hour: Int = 0, minute: Int = 0): Long =
        LocalDateTime.of(date, java.time.LocalTime.of(hour, minute))
            .atZone(utc)
            .toInstant()
            .toEpochMilli()

    @Test
    fun middayResolvesToMidnightOfTheSameLocalDay() {
        val date = LocalDate.of(2026, 3, 5)
        assertEquals(ms(date), DayRangeResolver.startOfDayMs(ms(date, 13, 45), utc))
    }

    @Test
    fun exactMidnightStaysUnchanged() {
        val date = LocalDate.of(2026, 12, 31)
        assertEquals(ms(date), DayRangeResolver.startOfDayMs(ms(date), utc))
    }

    @Test
    fun aMinuteBeforeMidnightBelongsToThePreviousDay() {
        val date = LocalDate.of(2026, 3, 5)
        val oneMinuteBefore = ms(date, 23, 59)
        assertEquals(ms(date), DayRangeResolver.startOfDayMs(oneMinuteBefore, utc))
    }

    @Test
    fun lastMinuteBeforeMidnightClampsToPreviousDayStart() {
        val date = LocalDate.of(2026, 3, 5)
        val nextMidnight = ms(date.plusDays(1))
        assertEquals(ms(date), DayRangeResolver.startOfDayMs(nextMidnight - 1L, utc))
    }
}
