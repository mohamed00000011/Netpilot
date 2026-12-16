package com.netpilot.app.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnomalyBaselineTest {

    private val bucket = UsageAggregator.DEFAULT_BUCKET_MS
    private val hour = UsageSyncWindow.HOUR_MS
    private val day = UsageSyncWindow.DAY_MS

    private fun row(pkg: String, bucketIndex: Long, bytes: Long) =
        BucketWindowEstimator.Row(pkg, bucketStart = bucketIndex * bucket, bytes = bytes)

    @Test
    fun lastHourAndBaselineShareBoundaryWithoutDoubleCounting() {
        val now = 100L * bucket
        val lastHourStart = now - hour
        val baselineStart = lastHourStart - 7L * day

        // One full 2-hour bucket that straddles the last-hour start (half in each window)
        // plus a full bucket well inside the baseline (7 days earlier is 84 buckets back).
        val boundaryBucketIndex = 99L // covers [99*bucket, 100*bucket)
        val rows = listOf(
            row("app", 90L, 1000L),
            row("app", boundaryBucketIndex, 800L),
        )

        val split = AnomalyBaseline.split(
            rows = rows,
            lastHourStartMs = lastHourStart,
            nowMs = now,
            baselineStartMs = baselineStart,
        )

        // The last hour covers the second half of the boundary bucket: 400 bytes.
        assertEquals(400L, split.lastHourBytes["app"])
        // The baseline covers the first half of the boundary bucket (400) plus the older
        // full bucket (1000), and nothing from inside the last hour.
        assertEquals(1400L, split.baselineBytes["app"])
    }

    @Test
    fun packagesAreKeptSeparate() {
        val now = 200L * bucket
        val lastHourStart = now - hour
        val rows = listOf(row("a", 199L, 600L), row("b", 198L, 300L), row("c", 199L, 500L))
        val split = AnomalyBaseline.split(
            rows = rows,
            lastHourStartMs = lastHourStart,
            nowMs = now,
            baselineStartMs = lastHourStart - 7L * day,
        )
        assertEquals(300L, split.lastHourBytes["a"])
        assertEquals(250L, split.lastHourBytes["c"])
        assertEquals(300L, split.baselineBytes["a"])
        assertEquals(300L, split.baselineBytes["b"])
        assertNull(split.lastHourBytes["b"])
    }

    @Test
    fun invalidWindowsReturnEmptyMaps() {
        val split = AnomalyBaseline.split(
            rows = listOf(row("app", 1L, 500L)),
            lastHourStartMs = 10L * bucket,
            nowMs = 10L * bucket,
            baselineStartMs = 0L,
        )
        assertTrue(split.lastHourBytes.isEmpty())
        assertTrue(split.baselineBytes.isEmpty())

        val inverted = AnomalyBaseline.split(
            rows = listOf(row("app", 1L, 500L)),
            lastHourStartMs = 5L * bucket,
            nowMs = 10L * bucket,
            baselineStartMs = 6L * bucket,
        )
        assertTrue(inverted.lastHourBytes.isEmpty())
        assertTrue(inverted.baselineBytes.isEmpty())
    }

    @Test
    fun emptyRowsReturnEmptyMaps() {
        val split = AnomalyBaseline.split(
            rows = emptyList(),
            lastHourStartMs = 10L * bucket - hour,
            nowMs = 10L * bucket,
            baselineStartMs = 10L * bucket - hour - 7L * day,
        )
        assertTrue(split.lastHourBytes.isEmpty())
        assertTrue(split.baselineBytes.isEmpty())
    }

    @Test
    fun earlyBucketSpikeUsesObservableElapsedSpanNotFullTwoHours() {
        // 15 minutes into bucket [10*bucket, 11*bucket): a 60 MB spike must read 60 MB in last hour,
        // not 60 * 15 / 120 = 7.5 MB.
        val bucketStart = 10L * bucket
        val fifteenMin = 15L * 60_000L
        val now = bucketStart + fifteenMin
        val lastHourStart = now - hour
        val baselineStart = lastHourStart - 7L * day
        val spike = 60L * 1024L * 1024L

        val split = AnomalyBaseline.split(
            rows = listOf(BucketWindowEstimator.Row("spike", bucketStart = bucketStart, bytes = spike)),
            lastHourStartMs = lastHourStart,
            nowMs = now,
            baselineStartMs = baselineStart,
        )
        assertEquals(spike, split.lastHourBytes["spike"])
    }
}
