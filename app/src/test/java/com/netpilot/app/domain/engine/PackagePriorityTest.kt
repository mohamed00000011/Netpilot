package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.DataPackage
import com.netpilot.app.domain.model.NetworkType
import com.netpilot.app.domain.model.PackageForecast
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class PackagePriorityTest {

    private fun forecast(
        remaining: Long,
        usedPercent: Double,
        limit: Long = 1_000_000L,
    ) = PackageForecast(
        packageId = 1L,
        usedBytes = (limit - remaining).coerceAtLeast(0L),
        remainingBytes = remaining,
        usedPercent = usedPercent,
        dailyAvgBytesPerDay = 0.0,
        estimatedDaysLeft = null,
        willLastUntilRenewal = false,
        cycleStartDate = LocalDate.of(2026, 1, 1),
        cycleEndDate = LocalDate.of(2026, 2, 1),
        cycleKey = "k",
    )

    private fun pkg(id: Long, limit: Long = 1_000_000L) = DataPackage(
        id = id,
        name = "package-$id",
        networkType = NetworkType.MOBILE,
        limitBytes = limit,
        cycleStartDay = 1,
    )

    @Test
    fun remainingPercentRoundsAndNeverClaimsExhaustionWhileBytesRemain() {
        assertEquals(25, PackagePriority.remainingPercent(1_000L, 250L, 75.0))
        assertEquals(20, PackagePriority.remainingPercent(1_000L, 204L, 79.6))
        // 99.96% used rounds to 0 remaining, but bytes are left so it must show 1.
        assertEquals(1, PackagePriority.remainingPercent(1_000L, 4L, 99.96))
        assertEquals(100, PackagePriority.remainingPercent(1_000L, 1_000L, 0.0))
        assertEquals(100, PackagePriority.remainingPercent(1_000L, 500L, Double.NaN))
    }

    @Test
    fun exhaustedOrZeroLimitPackagesReportZero() {
        assertEquals(0, PackagePriority.remainingPercent(1_000L, 0L, 100.0))
        assertEquals(0, PackagePriority.remainingPercent(1_000L, 0L, 350.0))
        assertEquals(0, PackagePriority.remainingPercent(0L, 0L, 0.0))
    }

    @Test
    fun mostCriticalPicksTheLowestRemainingPercent() {
        val healthy = pkg(id = 1L) to forecast(remaining = 900L, usedPercent = 10.0)
        val critical = pkg(id = 2L) to forecast(remaining = 100L, usedPercent = 90.0)
        val middle = pkg(id = 3L) to forecast(remaining = 500L, usedPercent = 50.0)

        assertEquals(2L, PackagePriority.mostCritical(listOf(healthy, critical, middle))?.first?.id)
        assertEquals(3L, PackagePriority.mostCritical(listOf(healthy, middle))?.first?.id)
    }

    @Test
    fun mostCriticalOfEmptyListIsNull() {
        assertNull(PackagePriority.mostCritical(emptyList()))
    }
}
