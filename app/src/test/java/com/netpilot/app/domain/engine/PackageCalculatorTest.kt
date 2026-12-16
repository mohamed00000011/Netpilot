package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.DataPackage
import com.netpilot.app.domain.model.NetworkType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

class PackageCalculatorTest {

    private val utc = ZoneId.of("UTC")
    private val mb = 1024L * 1024L
    private val gb = 1024L * mb

    private fun dayStartMs(date: LocalDate): Long =
        date.atStartOfDay(utc).toInstant().toEpochMilli()

    private fun pkg(
        limitBytes: Long = 10 * gb,
        initialUsedBytes: Long = 0L,
        cycleStartDay: Int = 1,
        cycleResetAt: Long? = null,
        trackedDeltaBytes: Long = 0L,
        createdAt: Long = 0L,
        id: Long = 1L,
        isActive: Boolean = true,
    ) = DataPackage(
        id = id,
        name = "Test",
        networkType = NetworkType.MOBILE,
        limitBytes = limitBytes,
        initialUsedBytes = initialUsedBytes,
        cycleStartDay = cycleStartDay,
        cycleResetAt = cycleResetAt,
        trackedDeltaBytes = trackedDeltaBytes,
        createdAt = createdAt,
        isActive = isActive,
    )

    @Test
    fun resolveCycleDayClampsDay31ToMonthLength() {
        assertEquals(LocalDate.of(2026, 2, 28), PackageCalculator.resolveCycleDay(YearMonth.of(2026, 2), 31))
        assertEquals(LocalDate.of(2028, 2, 29), PackageCalculator.resolveCycleDay(YearMonth.of(2028, 2), 31))
        assertEquals(LocalDate.of(2026, 4, 30), PackageCalculator.resolveCycleDay(YearMonth.of(2026, 4), 31))
    }

    @Test
    fun currentCycleHandlesDay31InFebruary() {
        // 2026-02-15 with renewal day 31: cycle is [Jan 31, Feb 28).
        val (start, end) = PackageCalculator.currentCycle(LocalDate.of(2026, 2, 15), 31)
        assertEquals(LocalDate.of(2026, 1, 31), start)
        assertEquals(LocalDate.of(2026, 2, 28), end)
    }

    @Test
    fun renewalDayStartsNewCycleExclusive() {
        // On Feb 28 (renewal day) a new cycle starts: [Feb 28, Mar 31).
        val (start, end) = PackageCalculator.currentCycle(LocalDate.of(2026, 2, 28), 31)
        assertEquals(LocalDate.of(2026, 2, 28), start)
        assertEquals(LocalDate.of(2026, 3, 31), end)
        // Day before renewal stays in the old cycle.
        val (prevStart, prevEnd) = PackageCalculator.currentCycle(LocalDate.of(2026, 2, 27), 31)
        assertEquals(LocalDate.of(2026, 1, 31), prevStart)
        assertEquals(LocalDate.of(2026, 2, 28), prevEnd)
    }

    @Test
    fun remainingBytesAndPercentAreComputed() {
        val start = LocalDate.of(2026, 3, 1)
        val now = dayStartMs(start.plusDays(9)) // 9 days elapsed
        val p = pkg(
            limitBytes = 10 * gb,
            trackedDeltaBytes = 2 * gb,
            createdAt = dayStartMs(start),
        )
        val forecast = PackageCalculator.calculate(p, now, utc)

        assertEquals(LocalDate.of(2026, 3, 1), forecast.cycleStartDate)
        assertEquals(LocalDate.of(2026, 4, 1), forecast.cycleEndDate)
        assertEquals("2026-03-01_0", forecast.cycleKey)
        assertEquals(2 * gb, forecast.usedBytes)
        assertEquals(8 * gb, forecast.remainingBytes)
        assertEquals(20.0, forecast.usedPercent, 1e-6)
    }

    @Test
    fun remainingBytesNeverGoesNegative() {
        val now = dayStartMs(LocalDate.of(2026, 3, 10))
        val p = pkg(
            limitBytes = 1 * gb,
            trackedDeltaBytes = 3 * gb,
            createdAt = dayStartMs(LocalDate.of(2026, 3, 1)),
        )
        val forecast = PackageCalculator.calculate(p, now, utc)
        assertEquals(0L, forecast.remainingBytes)
        assertEquals(300.0, forecast.usedPercent, 1e-6)
        assertEquals(0, forecast.estimatedDaysLeft)
        assertFalse(forecast.willLastUntilRenewal)
    }

    @Test
    fun initialUsedBytesIsAddedToUsageButExcludedFromDailyAverage() {
        val start = LocalDate.of(2026, 3, 1)
        val createdAt = dayStartMs(start)
        val now = dayStartMs(start.plusDays(10)) // 10 days elapsed
        val p = pkg(
            limitBytes = 10 * gb,
            initialUsedBytes = 1 * gb,
            trackedDeltaBytes = 100 * mb,
            createdAt = createdAt,
        )
        val forecast = PackageCalculator.calculate(p, now, utc)

        assertEquals(1 * gb + 100 * mb, forecast.usedBytes)
        assertEquals(10 * gb - (1 * gb + 100 * mb), forecast.remainingBytes)
        // Daily average uses trackedDeltaBytes only: 100 MB / 10 days = 10 MB/day.
        assertEquals(10 * mb.toDouble(), forecast.dailyAvgBytesPerDay, 0.01)
    }

    @Test
    fun initialUsedBytesIsIgnoredInLaterCyclesOrAfterReset() {
        val start = LocalDate.of(2026, 3, 1)
        val now = dayStartMs(start.plusDays(5))

        // Package created before this cycle.
        val old = pkg(
            limitBytes = 10 * gb,
            initialUsedBytes = 1 * gb,
            trackedDeltaBytes = 500 * mb,
            createdAt = dayStartMs(LocalDate.of(2026, 1, 1)),
        )
        val oldForecast = PackageCalculator.calculate(old, now, utc)
        assertEquals(500 * mb, oldForecast.usedBytes)

        // Package reset manually in this cycle.
        val reset = pkg(
            limitBytes = 10 * gb,
            initialUsedBytes = 1 * gb,
            trackedDeltaBytes = 500 * mb,
            createdAt = dayStartMs(start),
            cycleResetAt = dayStartMs(start.plusDays(1)),
        )
        val resetForecast = PackageCalculator.calculate(reset, now, utc)
        assertEquals(500 * mb, resetForecast.usedBytes)
        assertEquals("2026-03-01_${dayStartMs(start.plusDays(1))}", resetForecast.cycleKey)
    }

    @Test
    fun forecastReturnsNullWhenThereIsNoTrackedUsage() {
        val start = LocalDate.of(2026, 3, 1)
        val now = dayStartMs(start.plusDays(3))
        val p = pkg(
            limitBytes = 5 * gb,
            initialUsedBytes = 1 * gb,
            createdAt = dayStartMs(start),
        )
        val forecast = PackageCalculator.calculate(p, now, utc)
        assertEquals(0.0, forecast.dailyAvgBytesPerDay, 0.0)
        assertNull(forecast.estimatedDaysLeft)
        assertTrue(forecast.willLastUntilRenewal)
    }

    @Test
    fun forecastEstimatesDaysLeftAndRenewalComparison() {
        val start = LocalDate.of(2026, 3, 1)
        val now = dayStartMs(start.plusDays(1)) // 1 day elapsed

        // 10 MB used in 1 day -> avg 10 MB/day, remaining 90 MB -> 9 days left.
        val p = pkg(
            limitBytes = 100 * mb,
            trackedDeltaBytes = 10 * mb,
            createdAt = dayStartMs(start),
        )
        val forecast = PackageCalculator.calculate(p, now, utc)
        assertEquals(10 * mb.toDouble(), forecast.dailyAvgBytesPerDay, 0.01)
        assertEquals(9, forecast.estimatedDaysLeft)
        // 2026-03-02 + 9 days = 2026-03-11 < 2026-04-01 -> will not last.
        assertFalse(forecast.willLastUntilRenewal)

        // Small usage lasts until renewal.
        val slow = pkg(
            limitBytes = 100 * mb,
            trackedDeltaBytes = 1 * mb,
            createdAt = dayStartMs(start),
        )
        val slowForecast = PackageCalculator.calculate(slow, now, utc)
        assertEquals(99, slowForecast.estimatedDaysLeft)
        assertTrue(slowForecast.willLastUntilRenewal)
    }

    @Test
    fun calculateActiveSupportsMultipleActivePackages() {
        val now = dayStartMs(LocalDate.of(2026, 3, 5))
        val active1 = pkg(id = 1, trackedDeltaBytes = 1 * gb, createdAt = dayStartMs(LocalDate.of(2026, 3, 1)))
        val active2 = pkg(id = 2, trackedDeltaBytes = 2 * gb, createdAt = dayStartMs(LocalDate.of(2026, 3, 1)))
        val inactive = pkg(id = 3, isActive = false, createdAt = dayStartMs(LocalDate.of(2026, 3, 1)))

        val forecasts = PackageCalculator.calculateActive(listOf(active1, active2, inactive), now, utc)
        assertEquals(listOf(1L, 2L), forecasts.map { it.packageId })
    }
}
