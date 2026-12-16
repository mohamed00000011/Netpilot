package com.netpilot.app.ui.dashboard

import com.netpilot.app.domain.model.DataPackage
import com.netpilot.app.domain.model.NetworkType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class DashboardSummaryBuilderTest {

    private fun entry(
        key: String,
        label: String,
        rx: Long,
        tx: Long = 0L,
        system: Boolean = false,
        deleted: Boolean = false,
    ) = DashboardAppEntry(
        key = key,
        label = label,
        isSystemApp = system,
        isDeleted = deleted,
        rxBytes = rx,
        txBytes = tx,
    )

    @Test
    fun topAppsReturnsAtMostFiveSortedDescending() {
        val entries = listOf(
            entry("a", "A", 100),
            entry("b", "B", 900),
            entry("c", "C", 500),
            entry("d", "D", 1200),
            entry("e", "E", 50),
            entry("f", "F", 300),
            entry("g", "G", 700),
        )
        val result = DashboardSummaryBuilder.topApps(entries)
        assertEquals(5, result.size)
        assertEquals(listOf("D", "B", "G", "C", "F"), result.map { it.entry.label })
        assertEquals(1f, result.first().progress, 0.0001f)
        assertEquals(300f / 1200f, result.last().progress, 0.0001f)
    }

    @Test
    fun topAppsSkipsZeroUsageAndHandlesEmptyInput() {
        val result = DashboardSummaryBuilder.topApps(
            listOf(entry("a", "A", 0), entry("b", "B", 0)),
        )
        assertTrue(result.isEmpty())
        assertTrue(DashboardSummaryBuilder.topApps(emptyList()).isEmpty())
    }

    @Test
    fun topAppsIgnoresLimitChipWhenLimitIsNotPositive() {
        val result = DashboardSummaryBuilder.topApps(listOf(entry("a", "A", 10)), limit = 0)
        assertTrue(result.isEmpty())
    }

    @Test
    fun activePackageCardsSkipInactivePackagesAndMapForecast() {
        val zone = ZoneId.of("UTC")
        val now = LocalDate.of(2026, 12, 16).atStartOfDay(zone).toInstant().toEpochMilli() + 86_400_000L
        val active = DataPackage(
            id = 1L,
            name = "باقة البيت",
            networkType = NetworkType.WIFI,
            limitBytes = 10L * 1024L * 1024L * 1024L,
            cycleStartDay = 1,
            trackedDeltaBytes = 2L * 1024L * 1024L * 1024L,
            isActive = true,
            createdAt = now - 5L * 86_400_000L,
        )
        val inactive = active.copy(id = 2L, name = "باقة قديمة", isActive = false)
        val cards = DashboardSummaryBuilder.activePackageCards(listOf(active, inactive), now, zone)
        assertEquals(1, cards.size)
        val card = cards.single()
        assertEquals("باقة البيت", card.name)
        assertEquals(2L * 1024L * 1024L * 1024L, card.usedBytes)
        assertEquals(8L * 1024L * 1024L * 1024L, card.remainingBytes)
        assertEquals(0.2f, card.usedPercent, 0.0001f)
        assertFalse(card.exhausted)
    }

    @Test
    fun exhaustedPackageIsMarkedExhausted() {
        val zone = ZoneId.of("UTC")
        val now = LocalDate.of(2026, 12, 16).atStartOfDay(zone).toInstant().toEpochMilli()
        val pkg = DataPackage(
            id = 3L,
            name = "منتهية",
            networkType = NetworkType.MOBILE,
            limitBytes = 1024L,
            cycleStartDay = 1,
            trackedDeltaBytes = 2048L,
            isActive = true,
            createdAt = now - 86_400_000L,
        )
        val card = DashboardSummaryBuilder.activePackageCards(listOf(pkg), now, zone).single()
        assertTrue(card.exhausted)
        assertEquals(0L, card.remainingBytes)
        assertEquals(1f, card.usedPercent, 0.0001f)
    }

    @Test
    fun cycleUsageTotalSumsActiveCardsWithOverflowProtection() {
        val zone = ZoneId.of("UTC")
        val now = LocalDate.of(2026, 12, 16).atStartOfDay(zone).toInstant().toEpochMilli()
        val pkg = DataPackage(
            id = 1L,
            name = "أ",
            networkType = NetworkType.WIFI,
            limitBytes = 1000L,
            cycleStartDay = 1,
            trackedDeltaBytes = 300L,
            isActive = true,
            createdAt = now - 86_400_000L,
        )
        val cards = DashboardSummaryBuilder.activePackageCards(
            listOf(pkg, pkg.copy(id = 2L, trackedDeltaBytes = 450L)),
            now,
            zone,
        )
        assertEquals(750L, DashboardSummaryBuilder.cycleUsageTotal(cards))
        assertEquals(0L, DashboardSummaryBuilder.cycleUsageTotal(emptyList()))
        assertEquals(
            Long.MAX_VALUE,
            DashboardSummaryBuilder.cycleUsageTotal(
                listOf(
                    DashboardPackageCard(1L, "a", Long.MAX_VALUE - 1L, 10L, 0L, 0f, null, false),
                    DashboardPackageCard(2L, "b", 5L, 10L, 0L, 0f, null, false),
                ),
            ),
        )
    }

    @Test
    fun speedSummaryClampsNegativeValuesAndReportsLimit() {
        val summary = DashboardSummaryBuilder.speedSummary(true, 1000, -5)
        assertTrue(summary.enabled)
        assertEquals(1000, summary.downloadKbps)
        assertEquals(0, summary.uploadKbps)
        assertTrue(summary.hasLimit)

        val unlimited = DashboardSummaryBuilder.speedSummary(false, 0, 0)
        assertFalse(unlimited.hasLimit)
    }
}
