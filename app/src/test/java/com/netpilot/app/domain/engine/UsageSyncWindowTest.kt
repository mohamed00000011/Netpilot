package com.netpilot.app.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageSyncWindowTest {

    private val now = 1_800_000_000_000L
    private val day = UsageSyncWindow.DAY_MS

    @Test
    fun firstSyncLooksBackSevenDaysFromAnAlignedBucket() {
        val start = UsageSyncWindow.computeStart(
            clearedAtMs = 0L,
            lastSyncMs = null,
            nowMs = now,
        )
        assertEquals(UsageSyncWindow.alignBucketStart(now - 7L * day), start)
        assertTrue(start <= now - 7L * day)
        assertTrue(start > now - 7L * day - UsageAggregator.DEFAULT_BUCKET_MS)
    }

    @Test
    fun firstSyncRespectsClearedAtTimestamp() {
        val clearedAt = now - 2L * day
        val start = UsageSyncWindow.computeStart(
            clearedAtMs = clearedAt,
            lastSyncMs = null,
            nowMs = now,
        )
        assertEquals(clearedAt, start)
    }

    @Test
    fun subsequentSyncAlignsToBucketStart() {
        val clearedAt = 0L
        val withoutCursor = UsageSyncWindow.computeStart(
            clearedAtMs = clearedAt,
            lastSyncMs = null,
            nowMs = now,
        )
        assertEquals(UsageSyncWindow.alignBucketStart(now - 7L * day), withoutCursor)

        val recentCursor = now - 60_000L
        val withRecentCursor = UsageSyncWindow.computeStart(
            clearedAtMs = clearedAt,
            lastSyncMs = recentCursor,
            nowMs = now,
        )
        assertEquals(UsageSyncWindow.alignBucketStart(recentCursor), withRecentCursor)
        assertEquals(0L, withRecentCursor % UsageAggregator.DEFAULT_BUCKET_MS)
    }

    @Test
    fun cursorOlderThanOneDayIsStillHonouredUpToSevenDays() {
        val oldCursor = now - 2L * day
        val start = UsageSyncWindow.computeStart(
            clearedAtMs = 0L,
            lastSyncMs = oldCursor,
            nowMs = now,
        )
        assertEquals(UsageSyncWindow.alignBucketStart(oldCursor), start)
    }

    @Test
    fun veryOldCursorFallsBackToSevenDayRetentionFloor() {
        val veryOldCursor = now - 30L * day
        val start = UsageSyncWindow.computeStart(
            clearedAtMs = 0L,
            lastSyncMs = veryOldCursor,
            nowMs = now,
        )
        assertEquals(UsageSyncWindow.alignBucketStart(now - 7L * day), start)
    }

    @Test
    fun alignmentReturnsStartOfContainingTwoHourBucket() {
        val bucket = UsageAggregator.DEFAULT_BUCKET_MS
        val endOfBucket = 10L * bucket + bucket - 1L
        assertEquals(10L * bucket, UsageSyncWindow.alignBucketStart(endOfBucket))
        assertEquals(10L * bucket, UsageSyncWindow.alignBucketStart(10L * bucket))
        assertEquals(0L, UsageSyncWindow.alignBucketStart(0L))
    }

    @Test
    fun clearedAtAlwaysWinsWhenNewer() {
        val clearedAt = now - 10_000L
        val start = UsageSyncWindow.computeStart(
            clearedAtMs = clearedAt,
            lastSyncMs = now - 60_000L,
            nowMs = now,
        )
        assertEquals(clearedAt, start)
    }

    @Test
    fun futureCursorIsIgnored() {
        val start = UsageSyncWindow.computeStart(
            clearedAtMs = 0L,
            lastSyncMs = now + day,
            nowMs = now,
        )
        assertEquals(UsageSyncWindow.alignBucketStart(now - 7L * day), start)
    }

    @Test
    fun clampToWindowNeverReturnsTimestampBeforeTheWindow() {
        val windowStart = now - 2L * day
        assertEquals(windowStart, UsageSyncWindow.clampToWindow(windowStart - 1L, windowStart))
        assertEquals(windowStart, UsageSyncWindow.clampToWindow(0L, windowStart))
        assertEquals(windowStart + 5L, UsageSyncWindow.clampToWindow(windowStart + 5L, windowStart))
    }

    @Test
    fun slicesCoverTheWholeWindowInBucketSteps() {
        val bucket = UsageAggregator.DEFAULT_BUCKET_MS
        val start = 10L * bucket + 1_000L
        val slices = UsageSyncWindow.slices(start, start + 3L * bucket)

        assertEquals(4, slices.size)
        assertEquals(start, slices.first().startMs)
        assertEquals(11L * bucket, slices.first().endMs)
        assertEquals(start + 3L * bucket, slices.last().endMs)
        for (slice in slices) {
            assertTrue(slice.startMs < slice.endMs)
        }
    }

    @Test
    fun slicesAreBoundedAndEmptyForInvalidRanges() {
        val bucket = UsageAggregator.DEFAULT_BUCKET_MS
        assertTrue(UsageSyncWindow.slices(now, now).isEmpty())
        assertTrue(UsageSyncWindow.slices(now, now - 1L).isEmpty())

        val bounded = UsageSyncWindow.slices(now - 30L * day, now, bucket, maxSlices = 3)
        assertEquals(3, bounded.size)
    }

    @Test
    fun futureClearedAtAfterClockRollbackDoesNotFreezeSync() {
        val start = UsageSyncWindow.computeStart(
            clearedAtMs = now + day,
            lastSyncMs = null,
            nowMs = now,
        )
        assertEquals(UsageSyncWindow.alignBucketStart(now - 7L * day), start)
    }

    @Test
    fun prorateToBucketsEliminatesDoubleCountingAcrossMisalignedSystemBuckets() {
        val bucket = UsageAggregator.DEFAULT_BUCKET_MS // 2h
        val hour = UsageSyncWindow.HOUR_MS
        // System bucket 10:15..12:15 when syncing window [12:00, 12:30):
        // only 15m of 120m (1/8) falls inside 12:00..14:00, and 10:15..12:00 is not re-counted!
        val sysStart = 5L * bucket + 15L * 60_000L
        val sysEnd = sysStart + bucket
        val shares = UsageSyncWindow.prorateToBuckets(
            bucketStartMs = sysStart,
            bucketEndMs = sysEnd,
            windowStartMs = 6L * bucket,
            windowEndMs = 6L * bucket + 30L * 60_000L,
            bucketMs = bucket,
        )
        assertEquals(1, shares.size)
        assertEquals(6L * bucket, shares.single().alignedBucketStart)
        assertEquals(15L * 60_000L, shares.single().overlapMs)
        assertEquals(bucket, shares.single().totalSpanMs)

        // Already-completed aligned bucket [10:00, 12:00) yields empty for window [12:00, 12:30).
        val pastShares = UsageSyncWindow.prorateToBuckets(
            bucketStartMs = 5L * bucket,
            bucketEndMs = 6L * bucket,
            windowStartMs = 6L * bucket,
            windowEndMs = 6L * bucket + hour,
            bucketMs = bucket,
        )
        assertTrue(pastShares.isEmpty())
    }
}
