package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.AppUsageSummary
import com.netpilot.app.domain.model.DataPackage
import com.netpilot.app.domain.model.DisplayUnit
import com.netpilot.app.domain.model.NetworkType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class WidgetSummaryFormatterTest {

    private val zone = ZoneOffset.UTC
    private val nowMs = LocalDate.of(2026, 6, 15).atStartOfDay(zone).toInstant().toEpochMilli() + 3_600_000L

    @Test
    fun formatsWithoutActivePackages() {
        val result = WidgetSummaryFormatter.format(
            vpnRunning = false,
            todayTotalBytes = 512L * 1024L * 1024L,
            displayUnit = DisplayUnit.AUTO,
            activePackages = emptyList(),
            nowMs = nowMs,
            zoneId = zone,
        )

        assertFalse(result.vpnRunning)
        assertEquals("512 MB", result.todayUsageFormatted)
        assertEquals(WidgetSummaryFormatter.NO_ACTIVE_PACKAGE_TEXT, result.packageSummaryText)
        assertFalse(result.hasActivePackage)
        assertNull(result.primaryPackageRemainingPercent)
    }

    @Test
    fun formatsSingleActivePackageRemainingPercent() {
        val pkg = DataPackage(
            id = 1L,
            name = "باقة البيت",
            networkType = NetworkType.WIFI,
            limitBytes = 1_000_000_000L,
            trackedDeltaBytes = 250_000_000L,
            cycleStartDay = 1,
            isActive = true,
            createdAt = nowMs - 86_400_000L,
        )

        val result = WidgetSummaryFormatter.format(
            vpnRunning = true,
            todayTotalBytes = 1_536L * 1024L * 1024L,
            displayUnit = DisplayUnit.AUTO,
            activePackages = listOf(pkg),
            nowMs = nowMs,
            zoneId = zone,
        )

        assertTrue(result.vpnRunning)
        assertEquals("1.5 GB", result.todayUsageFormatted)
        assertTrue(result.hasActivePackage)
        assertEquals(75, result.primaryPackageRemainingPercent)
        assertEquals("باقة البيت: متبقي 75%", result.packageSummaryText)
    }

    @Test
    fun selectsLowestRemainingPercentAmongMultipleActivePackages() {
        val wifiPkg = DataPackage(
            id = 1L,
            name = "واي فاي",
            networkType = NetworkType.WIFI,
            limitBytes = 1_000_000L,
            trackedDeltaBytes = 100_000L,
            cycleStartDay = 1,
            isActive = true,
            createdAt = nowMs - 86_400_000L,
        )
        val mobilePkg = DataPackage(
            id = 2L,
            name = "موبايل",
            networkType = NetworkType.MOBILE,
            limitBytes = 1_000_000L,
            trackedDeltaBytes = 800_000L,
            cycleStartDay = 1,
            isActive = true,
            createdAt = nowMs - 86_400_000L,
        )
        val inactivePkg = DataPackage(
            id = 3L,
            name = "معطلة",
            networkType = NetworkType.MOBILE,
            limitBytes = 1_000_000L,
            trackedDeltaBytes = 1_000_000L,
            cycleStartDay = 1,
            isActive = false,
            createdAt = nowMs - 86_400_000L,
        )

        val result = WidgetSummaryFormatter.format(
            vpnRunning = true,
            todayTotalBytes = 0L,
            displayUnit = DisplayUnit.MB,
            activePackages = listOf(wifiPkg, mobilePkg, inactivePkg),
            nowMs = nowMs,
            zoneId = zone,
        )

        assertEquals("0 MB", result.todayUsageFormatted)
        assertEquals(20, result.primaryPackageRemainingPercent)
        assertEquals("موبايل (+1): متبقي 20%", result.packageSummaryText)
    }

    @Test
    fun clampsExhaustedPackageAndNegativeTodayBytes() {
        val exhaustedPkg = DataPackage(
            id = 4L,
            name = "الباقة الأساسية",
            networkType = NetworkType.MOBILE,
            limitBytes = 1_000_000L,
            trackedDeltaBytes = 1_500_000L,
            cycleStartDay = 1,
            isActive = true,
            createdAt = nowMs - 86_400_000L,
        )

        val result = WidgetSummaryFormatter.format(
            vpnRunning = false,
            todayTotalBytes = -100L,
            displayUnit = DisplayUnit.AUTO,
            activePackages = listOf(exhaustedPkg),
            nowMs = nowMs,
            zoneId = zone,
        )

        assertEquals("0 B", result.todayUsageFormatted)
        assertEquals(0, result.primaryPackageRemainingPercent)
        assertEquals("الباقة الأساسية: انتهت (0%)", result.packageSummaryText)
    }

    @Test
    fun deviceTodayBytesExcludesAggregateRowAndSaturates() {
        val summaries = listOf(
            AppUsageSummary(packageName = "uid:-1", uid = -1, rxBytes = Long.MAX_VALUE, txBytes = Long.MAX_VALUE),
            AppUsageSummary(packageName = "a", uid = 1, rxBytes = Long.MAX_VALUE - 5L, txBytes = 10L),
            AppUsageSummary(packageName = "b", uid = 2, rxBytes = 20L, txBytes = 30L),
        )

        assertEquals(Long.MAX_VALUE, WidgetSummaryFormatter.deviceTodayBytes(summaries))
        assertEquals(
            100L,
            WidgetSummaryFormatter.deviceTodayBytes(
                summaries.drop(1).map { it.copy(rxBytes = 20L, txBytes = 30L) },
            ),
        )
        assertEquals(0L, WidgetSummaryFormatter.deviceTodayBytes(emptyList()))
    }

    @Test
    fun zeroLimitPackageReportsZeroPercentRemainingNotOneHundred() {
        val zeroLimit = DataPackage(
            id = 5L,
            name = "باقة صفرية",
            networkType = NetworkType.MOBILE,
            limitBytes = 0L,
            trackedDeltaBytes = 0L,
            cycleStartDay = 1,
            isActive = true,
            createdAt = nowMs - 86_400_000L,
        )
        val result = WidgetSummaryFormatter.format(
            vpnRunning = false,
            todayTotalBytes = 0L,
            displayUnit = DisplayUnit.AUTO,
            activePackages = listOf(zeroLimit),
            nowMs = nowMs,
            zoneId = zone,
        )
        assertEquals(0, result.primaryPackageRemainingPercent)
        assertEquals("باقة صفرية: انتهت (0%)", result.packageSummaryText)
    }

    @Test
    fun neverReportsExhaustedWhileBytesRemain() {
        val almostFull = DataPackage(
            id = 6L,
            name = "باقة شبه ممتلئة",
            networkType = NetworkType.MOBILE,
            limitBytes = 1_000_000L,
            trackedDeltaBytes = 999_600L, // 99.96% used -> 0.04% remaining rounds to 0
            cycleStartDay = 1,
            isActive = true,
            createdAt = nowMs - 86_400_000L,
        )
        val result = WidgetSummaryFormatter.format(
            vpnRunning = false,
            todayTotalBytes = 0L,
            displayUnit = DisplayUnit.AUTO,
            activePackages = listOf(almostFull),
            nowMs = nowMs,
            zoneId = zone,
        )
        assertEquals(1, result.primaryPackageRemainingPercent)
        assertEquals("باقة شبه ممتلئة: متبقي 1%", result.packageSummaryText)
    }
}
