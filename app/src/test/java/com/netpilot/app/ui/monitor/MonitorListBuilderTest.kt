package com.netpilot.app.ui.monitor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MonitorListBuilderTest {

    private fun entry(
        key: String,
        label: String,
        rx: Long,
        tx: Long,
        foreground: Long = rx + tx,
        background: Long = 0L,
        system: Boolean = false,
        deleted: Boolean = false,
        anomaly: Boolean = false,
    ) = MonitorEntryInput(
        key = key,
        label = label,
        isSystemApp = system,
        isDeleted = deleted,
        rxBytes = rx,
        txBytes = tx,
        foregroundBytes = foreground,
        backgroundBytes = background,
        lastConnectedAt = 1000L,
        hasAnomaly = anomaly,
    )

    @Test
    fun sortsByTotalUsageDescending() {
        val result = MonitorListBuilder.build(
            listOf(
                entry("a", "A", rx = 100, tx = 0),
                entry("b", "B", rx = 500, tx = 100),
                entry("c", "C", rx = 300, tx = 0),
            ),
            query = "",
        )
        assertEquals(listOf("B", "C", "A"), result.items.map { it.input.label })
        assertEquals(1f, result.items.first().progress, 0.0001f)
    }

    @Test
    fun filtersByAppNameIgnoringCaseAndSpaces() {
        val result = MonitorListBuilder.build(
            listOf(
                entry("yt", "YouTube", rx = 1000, tx = 0),
                entry("wa", "WhatsApp", rx = 500, tx = 0),
                entry("ch", "Chrome", rx = 200, tx = 0),
            ),
            query = "  tube ",
        )
        assertEquals(listOf("YouTube"), result.items.map { it.input.label })
        assertEquals(1000L, result.items.single().input.totalBytes)
    }

    @Test
    fun totalsIncludeAllEntriesEvenWhenSearchFiltersList() {
        val result = MonitorListBuilder.build(
            listOf(
                entry("yt", "YouTube", rx = 1000, tx = 100),
                entry("wa", "WhatsApp", rx = 500, tx = 50),
            ),
            query = "whats",
        )
        assertEquals(1, result.items.size)
        assertEquals(1500L, result.totalRxBytes)
        assertEquals(150L, result.totalTxBytes)
        assertEquals(1650L, result.totalBytes)
    }

    @Test
    fun progressIsRelativeToHighestVisibleUsage() {
        val result = MonitorListBuilder.build(
            listOf(
                entry("a", "A", rx = 100, tx = 0),
                entry("b", "B", rx = 400, tx = 0),
            ),
            query = "",
        )
        assertEquals(0.25f, result.items.first { it.input.key == "a" }.progress, 0.0001f)
        assertEquals(1f, result.items.first { it.input.key == "b" }.progress, 0.0001f)
    }

    @Test
    fun emptyInputProducesEmptyListAndZeroTotals() {
        val result = MonitorListBuilder.build(emptyList(), query = "x")
        assertTrue(result.items.isEmpty())
        assertEquals(0L, result.totalBytes)
    }

    @Test
    fun tiesAreSortedByLabel() {
        val result = MonitorListBuilder.build(
            listOf(
                entry("b", "Beta", rx = 100, tx = 0),
                entry("a", "Alpha", rx = 100, tx = 0),
            ),
            query = "",
        )
        assertEquals(listOf("Alpha", "Beta"), result.items.map { it.input.label })
    }

    @Test
    fun mergesDuplicatePackageRowsIntoSingleItem() {
        val result = MonitorListBuilder.build(
            listOf(
                entry("com.app", "App", rx = 100, tx = 10, foreground = 90, background = 20),
                entry(
                    "com.app",
                    "App",
                    rx = 200,
                    tx = 20,
                    foreground = 180,
                    background = 40,
                    system = true,
                    anomaly = true,
                ),
                entry("other", "Other", rx = 50, tx = 5),
            ),
            query = "",
        )
        val merged = result.items.single { it.input.key == "com.app" }.input
        assertEquals(300L, merged.rxBytes)
        assertEquals(30L, merged.txBytes)
        assertEquals(270L, merged.foregroundBytes)
        assertEquals(60L, merged.backgroundBytes)
        assertTrue(merged.isSystemApp)
        assertTrue(merged.hasAnomaly)
        assertEquals(2, result.items.size)
        assertEquals(350L, result.totalRxBytes)
        assertEquals(35L, result.totalTxBytes)
    }

    @Test
    fun hugeUsageTotalsAndMergesSaturateInsteadOfOverflowing() {
        val result = MonitorListBuilder.build(
            listOf(
                entry("com.app", "App", rx = Long.MAX_VALUE, tx = 0),
                entry("com.app", "App", rx = 100, tx = Long.MAX_VALUE),
                entry("other", "Other", rx = 0, tx = 1),
            ),
            query = "",
        )
        val merged = result.items.first { it.input.key == "com.app" }.input
        assertEquals(Long.MAX_VALUE, merged.rxBytes)
        assertEquals(Long.MAX_VALUE, merged.txBytes)
        assertEquals(Long.MAX_VALUE, merged.totalBytes)
        assertEquals(Long.MAX_VALUE, result.totalRxBytes)
        assertEquals(Long.MAX_VALUE, result.totalTxBytes)
        assertEquals(Long.MAX_VALUE, result.totalBytes)
    }

    @Test
    fun excludesUidAllAggregateRow() {
        val result = MonitorListBuilder.build(
            listOf(
                entry("uid:-1", "إجمالي الاستهلاك", rx = 9000, tx = 1000, system = true),
                entry("uid:-5", "نقطة الاتصال (Hotspot)", rx = 400, tx = 100, system = true),
                entry("com.android.chrome", "Chrome", rx = 600, tx = 100),
            ),
            query = "",
        )
        assertEquals(listOf("Chrome", "نقطة الاتصال (Hotspot)"), result.items.map { it.input.label })
        assertEquals(1200L, result.totalBytes)
    }
}
