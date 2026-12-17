package com.netpilot.app.domain.model

import org.junit.Assert.assertEquals
import org.junit.Test

class UsageModelSaturationTest {

    @Test
    fun appUsageSummaryTotalSaturatesOnOverflow() {
        val summary = AppUsageSummary(
            packageName = "app",
            uid = 10001,
            rxBytes = Long.MAX_VALUE - 5L,
            txBytes = 10L,
        )
        assertEquals(Long.MAX_VALUE, summary.totalBytes)

        val normal = summary.copy(rxBytes = 10L, txBytes = 20L)
        assertEquals(30L, normal.totalBytes)
    }

    @Test
    fun usageSnapshotRecordTotalSaturatesAllFourDirections() {
        val record = UsageSnapshotRecord(
            bucketStart = 0L,
            packageName = "app",
            uid = 10001,
            networkType = NetworkType.WIFI,
            rxForegroundBytes = Long.MAX_VALUE - 5L,
            txForegroundBytes = 10L,
            rxBackgroundBytes = 20L,
            txBackgroundBytes = 30L,
        )
        assertEquals(Long.MAX_VALUE, record.totalBytes)

        val normal = record.copy(
            rxForegroundBytes = 1L,
            txForegroundBytes = 2L,
            rxBackgroundBytes = 3L,
            txBackgroundBytes = 4L,
        )
        assertEquals(10L, normal.totalBytes)
    }
}
