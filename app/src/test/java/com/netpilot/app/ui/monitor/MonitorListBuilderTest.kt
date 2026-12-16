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
}
