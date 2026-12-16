package com.netpilot.app.domain.engine

import kotlin.math.roundToLong

/**
 * Estimates per-package bytes inside an arbitrary time window from 2-hour usage buckets.
 *
 * `usage_snapshots` rows are stored per 2-hour bucket, so filtering by `bucketStart` alone
 * includes up to two hours of bytes when only one hour is wanted. Each bucket is weighted by
 * the share of its observable data span (`min(bucketEnd, nowMs) - bucketStart`) that overlaps
 * the window, avoiding undercounting in-progress buckets early in their 2-hour window.
 */
object BucketWindowEstimator {

    data class Row(
        val packageName: String,
        val bucketStart: Long,
        val bytes: Long,
    )

    fun estimateWindowBytes(
        rows: List<Row>,
        windowStartMs: Long,
        windowEndMs: Long,
        bucketMs: Long = UsageAggregator.DEFAULT_BUCKET_MS,
        nowMs: Long = Long.MAX_VALUE,
    ): Map<String, Long> {
        if (windowEndMs <= windowStartMs || bucketMs <= 0L) return emptyMap()
        val totals = LinkedHashMap<String, Long>()
        for (row in rows) {
            if (row.bytes <= 0L) continue
            val bucketEnd = if (row.bucketStart > Long.MAX_VALUE - bucketMs) {
                Long.MAX_VALUE
            } else {
                row.bucketStart + bucketMs
            }
            val dataEnd = minOf(bucketEnd, nowMs)
            val overlapEnd = minOf(dataEnd, windowEndMs)
            val overlap = overlapEnd - maxOf(row.bucketStart, windowStartMs)
            if (overlap <= 0L) continue
            val span = dataEnd - row.bucketStart
            if (span <= 0L) continue
            val weighted = if (overlap >= span) {
                row.bytes
            } else {
                (row.bytes.toDouble() * overlap.toDouble() / span.toDouble()).roundToLong()
            }
            if (weighted <= 0L) continue
            val prev = totals[row.packageName] ?: 0L
            totals[row.packageName] = if (prev > Long.MAX_VALUE - weighted) Long.MAX_VALUE else prev + weighted
        }
        return totals
    }
}
