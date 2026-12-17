package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.DataPackage
import com.netpilot.app.domain.model.NetworkType
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class CycleRangeResolverTest {

    @Test
    fun emptyActivePackagesFallsBackToThirtyDays() {
        val nowMs = 1_700_000_000_000L
        val expected = nowMs - CycleRangeResolver.FALLBACK_WINDOW_MS
        assertEquals(expected, CycleRangeResolver.currentCycleStartMs(emptyList(), nowMs))
    }

    @Test
    fun fallbackNeverGoesNegativeForTinyTimestamps() {
        assertEquals(0L, CycleRangeResolver.currentCycleStartMs(emptyList(), 1_000L))
    }

    @Test
    fun inactivePackagesAreIgnored() {
        val nowMs = Instant.parse("2026-12-17T10:00:00Z").toEpochMilli()
        val inactive = DataPackage(
            id = 1L,
            name = "قديمة",
            networkType = NetworkType.WIFI,
            limitBytes = 10_000_000L,
            cycleStartDay = 1,
            isActive = false,
            createdAt = nowMs,
        )
        val active = inactive.copy(id = 2L, name = "نشطة", cycleStartDay = 15, isActive = true)
        val expected = PackageAttribution.cycleStartMs(active, nowMs)
        assertEquals(expected, CycleRangeResolver.currentCycleStartMs(listOf(inactive, active), nowMs))
    }

    @Test
    fun picksEarliestCycleStartAcrossActivePackages() {
        val nowMs = Instant.parse("2026-12-17T10:00:00Z").toEpochMilli()
        val pkgRecent = DataPackage(
            id = 1L,
            name = "Wi-Fi",
            networkType = NetworkType.WIFI,
            networkIdentifier = "Home",
            limitBytes = 100_000_000_000L,
            cycleStartDay = 15,
            alertThresholds = listOf(80),
            createdAt = nowMs,
        )
        val pkgOlder = pkgRecent.copy(
            id = 2L,
            name = "Mobile",
            networkType = NetworkType.MOBILE,
            cycleStartDay = 1,
        )

        val expected = PackageAttribution.cycleStartMs(pkgOlder, nowMs)
        val actual = CycleRangeResolver.currentCycleStartMs(listOf(pkgRecent, pkgOlder), nowMs)
        assertEquals(expected, actual)
    }
}
