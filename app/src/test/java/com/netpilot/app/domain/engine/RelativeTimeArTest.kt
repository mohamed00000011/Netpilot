package com.netpilot.app.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class RelativeTimeArTest {

    private val utc = ZoneId.of("UTC")
    private val now = ZonedDateTime.of(2026, 12, 16, 15, 0, 0, 0, utc)
    private val nowMs = now.toInstant().toEpochMilli()

    @Test
    fun returnsNullForMissingTimestamp() {
        assertNull(RelativeTimeAr.format(null, nowMs, utc))
        assertNull(RelativeTimeAr.format(0L, nowMs, utc))
    }

    @Test
    fun formatsRecentTimesInArabic() {
        assertEquals("الآن", RelativeTimeAr.format(nowMs - 10_000L, nowMs, utc))
        assertEquals("منذ 3 دقيقة", RelativeTimeAr.format(nowMs - 3 * 60_000L, nowMs, utc))
        assertEquals("اليوم 13:00", RelativeTimeAr.format(nowMs - 2 * 3_600_000L, nowMs, utc))
        assertEquals("منذ 5 يوم", RelativeTimeAr.format(nowMs - 5 * 86_400_000L, nowMs, utc))
    }

    @Test
    fun formatsOlderDatesAsTodayYesterdayOrDate() {
        val todayEarlier = now.withHour(8).withMinute(5).toInstant().toEpochMilli()
        assertEquals("اليوم 08:05", RelativeTimeAr.format(todayEarlier, nowMs, utc))

        val yesterday = now.minusDays(1).withHour(22).withMinute(30).toInstant().toEpochMilli()
        assertEquals("أمس 22:30", RelativeTimeAr.format(yesterday, nowMs, utc))

        val older = ZonedDateTime.of(2026, 9, 1, 10, 0, 0, 0, utc).toInstant().toEpochMilli()
        assertEquals("1/9/2026", RelativeTimeAr.format(older, nowMs, utc))
    }

    @Test
    fun handlesDstSpringForwardWithoutZeroOrOneDayBug() {
        val ny = ZoneId.of("America/New_York")
        // 2026-03-08 is spring-forward (23h day). 2026-03-07 23:50 -> 2026-03-09 00:10 is 23h20m.
        val thenMs = ZonedDateTime.of(2026, 3, 7, 23, 50, 0, 0, ny).toInstant().toEpochMilli()
        val curMs = ZonedDateTime.of(2026, 3, 9, 0, 10, 0, 0, ny).toInstant().toEpochMilli()
        assertEquals("منذ 2 يوم", RelativeTimeAr.format(thenMs, curMs, ny))
    }

    @Test
    fun handlesNegativeFutureAndLeapYearDates() {
        assertNull(RelativeTimeAr.format(-1L, nowMs, utc))
        assertEquals("الآن", RelativeTimeAr.format(nowMs + 60_000L, nowMs, utc))

        val leapDay = ZonedDateTime.of(2024, 2, 29, 12, 0, 0, 0, utc).toInstant().toEpochMilli()
        val nextDay = ZonedDateTime.of(2024, 3, 1, 12, 0, 0, 0, utc).toInstant().toEpochMilli()
        assertEquals("أمس 12:00", RelativeTimeAr.format(leapDay, nextDay, utc))
    }
}
