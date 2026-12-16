package com.netpilot.app.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BucketWindowEstimatorTest {

    private val bucket = UsageAggregator.DEFAULT_BUCKET_MS
    private val hour = UsageSyncWindow.HOUR_MS

    @Test
    fun fullyCoveredBucketCountsEveryByte() {
        val result = BucketWindowEstimator.estimateWindowBytes(
            rows = listOf(BucketWindowEstimator.Row("app", bucketStart = 10L * bucket, bytes = 600L)),
            windowStartMs = 10L * bucket,
            windowEndMs = 12L * bucket,
            bucketMs = bucket,
        )
        assertEquals(600L, result["app"])
    }

    @Test
    fun halfCoveredBucketIsWeightedByOverlap() {
        // Window covers the second half of a 2-hour bucket that holds 600 bytes.
        val result = BucketWindowEstimator.estimateWindowBytes(
            rows = listOf(BucketWindowEstimator.Row("app", bucketStart = 10L * bucket, bytes = 600L)),
            windowStartMs = 10L * bucket + hour,
            windowEndMs = 11L * bucket,
            bucketMs = bucket,
        )
        assertEquals(300L, result["app"])
    }

    @Test
    fun oneHourWindowAcrossTwoBucketsUsesOnlyTheOverlappingShare() {
        // 1-hour window centred on the 12*bucket boundary: quarter of each 2-hour bucket.
        val boundary = 12L * bucket
        val windowStart = boundary - hour / 2L
        val windowEnd = boundary + hour / 2L
        val result = BucketWindowEstimator.estimateWindowBytes(
            rows = listOf(
                BucketWindowEstimator.Row("app", bucketStart = 11L * bucket, bytes = 800L),
                BucketWindowEstimator.Row("app", bucketStart = 12L * bucket, bytes = 800L),
                BucketWindowEstimator.Row("app", bucketStart = 13L * bucket, bytes = 999L),
            ),
            windowStartMs = windowStart,
            windowEndMs = windowEnd,
            bucketMs = bucket,
        )
        // 800 bytes per 2-hour bucket is 400 bytes/hour, so one hour adds up to 400.
        assertEquals(400L, result["app"])
    }

    @Test
    fun packagesAreKeptSeparateAndEmptyOrInvalidInputsYieldNothing() {
        val result = BucketWindowEstimator.estimateWindowBytes(
            rows = listOf(
                BucketWindowEstimator.Row("a", bucketStart = 0L, bytes = 100L),
                BucketWindowEstimator.Row("b", bucketStart = 0L, bytes = 0L),
                BucketWindowEstimator.Row("c", bucketStart = 50L * bucket, bytes = 100L),
            ),
            windowStartMs = 0L,
            windowEndMs = bucket,
            bucketMs = bucket,
        )
        assertEquals(mapOf("a" to 100L), result)

        assertTrue(BucketWindowEstimator.estimateWindowBytes(emptyList(), 0L, hour).isEmpty())
        assertTrue(BucketWindowEstimator.estimateWindowBytes(emptyList(), bucket, 0L).isEmpty())
    }

    @Test
    fun largeByteCountsDoNotOverflowLongMultiplication() {
        val fiveTb = 5L * 1024L * 1024L * 1024L * 1024L
        val result = BucketWindowEstimator.estimateWindowBytes(
            rows = listOf(BucketWindowEstimator.Row("heavy", bucketStart = 0L, bytes = fiveTb)),
            windowStartMs = 0L,
            windowEndMs = hour,
            bucketMs = bucket,
        )
        assertEquals(fiveTb / 2L, result["heavy"])
    }

    @Test
    fun oddByteCountsRoundHalfUpAndNegativeInputsAreIgnored() {
        val r = BucketWindowEstimator.estimateWindowBytes(
            rows = listOf(
                BucketWindowEstimator.Row("odd", bucketStart = 0L, bytes = 1L),
                BucketWindowEstimator.Row("neg", bucketStart = 0L, bytes = -50L),
            ),
            windowStartMs = 0L,
            windowEndMs = hour,
            bucketMs = bucket,
        )
        assertEquals(1L, r["odd"])
        assertTrue("neg" !in r)
        assertTrue(BucketWindowEstimator.estimateWindowBytes(emptyList(), 0L, hour, bucketMs = 0L).isEmpty())
    }
}
