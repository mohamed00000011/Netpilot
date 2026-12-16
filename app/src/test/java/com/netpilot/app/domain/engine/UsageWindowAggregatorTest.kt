package com.netpilot.app.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageWindowAggregatorTest {

    private val bucket: Long = UsageAggregator.DEFAULT_BUCKET_MS // 2 hours
    private val hour: Long = 60L * 60L * 1000L
    private val day: Long = 24L * hour

    private fun row(
        pkg: String,
        bucketStart: Long,
        uid: Int = 1000,
        rx: Long = 0L,
        tx: Long = 0L,
        rxBg: Long = 0L,
        txBg: Long = 0L,
    ) = UsageWindowAggregator.Row(
        bucketStart = bucketStart,
        packageName = pkg,
        uid = uid,
        rxForegroundBytes = rx,
        txForegroundBytes = tx,
        rxBackgroundBytes = rxBg,
        txBackgroundBytes = txBg,
    )

    @Test
    fun fullBucketsAreCountedExactly() {
        val rows = listOf(
            row("a", bucketStart = 2 * bucket, rx = 100, tx = 50),
            row("a", bucketStart = 3 * bucket, rx = 200, tx = 25),
            row("b", bucketStart = 2 * bucket, rx = 10, tx = 5),
        )
        val result = UsageWindowAggregator.aggregate(
            rows = rows,
            windowStartMs = 2 * bucket,
            windowEndMs = 5 * bucket,
            bucketMs = bucket,
        )
        val a = result.first { it.packageName == "a" }
        assertEquals(300L, a.rxBytes)
        assertEquals(75L, a.txBytes)
        assertEquals(375L, a.foregroundBytes)
        assertEquals(0L, a.backgroundBytes)
        assertEquals(375L, result.first().totalBytes) // sorted by total desc
    }

    @Test
    fun midnightInsideABucketIsWeightedNotDropped() {
        // Local midnight at 21:00 UTC falls 1 hour into the 20:00-22:00 UTC bucket.
        val bucketStart = 20L * hour
        val midnight = 21L * hour
        val end = midnight + day // next local midnight, also mid-bucket
        val rows = listOf(
            row("a", bucketStart = bucketStart, rx = 800, tx = 0), // half inside the day
            row("a", bucketStart = midnight + hour, rx = 2000, tx = 0), // whole bucket inside
        )
        val result = UsageWindowAggregator.aggregate(rows, midnight, end, bucket)
        val a = result.single { it.packageName == "a" }
        assertEquals(400L + 2000L, a.rxBytes)
    }

    @Test
    fun runningBucketCountsFullyWhenItsStartIsInsideTheWindow() {
        // Bucket started at 14:00, now is 15:10 (stored bytes cover 14:00..15:10 only).
        val bucketStart = 14L * hour
        val now = 14L * hour + 70L * hour / 60L
        val rows = listOf(row("a", bucketStart = bucketStart, rx = 700, tx = 0))
        val result = UsageWindowAggregator.aggregate(
            rows = rows,
            windowStartMs = now - day,
            windowEndMs = now + 1L,
            bucketMs = bucket,
        )
        assertEquals(700L, result.single().rxBytes)
    }

    @Test
    fun slidingHourInsideARunningBucketIsScaledByElapsedShare() {
        // Bucket started 14:00; now 15:10; window [now-1h, now]: 60 of 70 elapsed minutes.
        val bucketStart = 14L * hour
        val now = 14L * hour + 70L * 60_000L
        val rows = listOf(row("a", bucketStart = bucketStart, rx = 700, tx = 0))
        val result = UsageWindowAggregator.aggregate(rows, now - hour, now + 1L, bucket)
        // 700 * 60 / 70 = 600
        assertEquals(600L, result.single().rxBytes)
    }

    @Test
    fun earlierBoundaryBucketIsScaledToThePartAfterStart() {
        // Window starts at 22:00 UTC inside bucket 21:00-23:00? Use bucket-aligned 21:00:
        val bucketStart = 4 * bucket
        val start = bucketStart + hour
        val rows = listOf(row("a", bucketStart = bucketStart, rx = 1000, tx = 0))
        val result = UsageWindowAggregator.aggregate(rows, start, start + 30 * day, bucket)
        assertEquals(500L, result.single().rxBytes)
    }

    @Test
    fun rowsOutsideTheWindowAreIgnored() {
        val rows = listOf(
            row("old", bucketStart = 0L, rx = 999),
            row("future", bucketStart = 10 * bucket, rx = 999),
        )
        val result = UsageWindowAggregator.aggregate(
            rows = rows,
            windowStartMs = 2 * bucket,
            windowEndMs = 5 * bucket,
            bucketMs = bucket,
        )
        assertTrue(result.isEmpty())
    }

    @Test
    fun duplicatePackageRowsMergeAndKeepSmallestUid() {
        val rows = listOf(
            row("a", bucketStart = bucket, uid = 10200, rx = 100, rxBg = 50),
            row("a", bucketStart = bucket, uid = 10100, tx = 30, txBg = 20),
        )
        val result = UsageWindowAggregator.aggregate(rows, bucket, 2 * bucket, bucket)
        val a = result.single()
        assertEquals(10100, a.uid)
        assertEquals(150L, a.rxBytes)
        assertEquals(50L, a.txBytes)
        assertEquals(130L, a.foregroundBytes)
        assertEquals(70L, a.backgroundBytes)
        assertEquals(200L, a.totalBytes)
    }

    @Test
    fun invalidWindowOrBucketReturnsEmpty() {
        val rows = listOf(row("a", bucketStart = bucket, rx = 10))
        assertTrue(UsageWindowAggregator.aggregate(rows, 10L, 10L, bucket).isEmpty())
        assertTrue(UsageWindowAggregator.aggregate(rows, 10L, 5L, bucket).isEmpty())
        assertTrue(UsageWindowAggregator.aggregate(rows, 0L, 5 * bucket, 0L).isEmpty())
        assertTrue(UsageWindowAggregator.aggregate(emptyList(), 0L, 5 * bucket, bucket).isEmpty())
    }

    @Test
    fun historicalWindowEndingMidBucketNeverDoubleCountsCompletedBucket() {
        // UTC+3 midnight falls at 21:00 UTC inside [20:00, 22:00) UTC bucket (nowMs is 10h later).
        val bucketStart = 20L * hour
        val midnight = 21L * hour
        val now = midnight + 10L * hour
        val rows = listOf(row("a", bucketStart = bucketStart, rx = 800, tx = 0))

        val yesterday = UsageWindowAggregator.aggregate(
            rows = rows,
            windowStartMs = midnight - day,
            windowEndMs = midnight,
            bucketMs = bucket,
            nowMs = now,
        ).single().rxBytes
        val today = UsageWindowAggregator.aggregate(
            rows = rows,
            windowStartMs = midnight,
            windowEndMs = now,
            bucketMs = bucket,
            nowMs = now,
        ).single().rxBytes

        assertEquals(400L, yesterday)
        assertEquals(400L, today)
        assertEquals(800L, yesterday + today)
    }

    @Test
    fun totalBytesSaturatesInsteadOfOverflowing() {
        val rows = listOf(
            row("huge", bucketStart = bucket, rx = Long.MAX_VALUE, tx = Long.MAX_VALUE),
        )
        val result = UsageWindowAggregator.aggregate(rows, bucket, 2 * bucket, bucket).single()
        assertEquals(Long.MAX_VALUE, result.rxBytes)
        assertEquals(Long.MAX_VALUE, result.txBytes)
        assertEquals(Long.MAX_VALUE, result.totalBytes)
    }

    @Test
    fun negativeComponentsAreClampedAndTotalsStayConsistent() {
        val rows = listOf(
            row("app", bucketStart = bucket, rx = 1000, tx = -500, rxBg = -200, txBg = 300),
        )
        val result = UsageWindowAggregator.aggregate(rows, bucket, 2 * bucket, bucket).single()
        assertEquals(1000L, result.rxBytes)
        assertEquals(300L, result.txBytes)
        assertEquals(1000L, result.foregroundBytes)
        assertEquals(300L, result.backgroundBytes)
    }
}
