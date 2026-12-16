package com.netpilot.app.domain.engine

/**
 * Pure-Kotlin time-window policy for NetworkStats collection.
 *
 * - The first sync (no previous cursor) looks back up to [INITIAL_LOOKBACK_MS] (7 days) so
 *   real usage appears immediately after granting Usage Access, while still respecting the
 *   user's "clear logs" timestamp.
 * - Later syncs start from the beginning of the 2-hour bucket that contains the last cursor,
 *   so queryDetails re-reads the whole bucket before it is replaced and no partial rows
 *   survive. The same 7-day retention floor bounds the window after a long offline period, so
 *   data is not silently dropped just because the cursor is older than one day.
 */
object UsageSyncWindow {

    const val HOUR_MS = 60L * 60 * 1000
    const val DAY_MS = 24L * HOUR_MS
    const val INITIAL_LOOKBACK_MS = 7L * DAY_MS

    /** 7 days of 2-hour buckets, the widest window the collector ever queries. */
    const val MAX_SUMMARY_SLICES = 96

    fun computeStart(
        clearedAtMs: Long,
        lastSyncMs: Long?,
        nowMs: Long,
    ): Long {
        val retentionStart = alignBucketStart(nowMs - INITIAL_LOOKBACK_MS)
        val clearedStart = if (clearedAtMs > nowMs) 0L else clearedAtMs.coerceAtLeast(0L)
        val cursorStart = if (lastSyncMs != null && lastSyncMs > 0L && lastSyncMs <= nowMs) {
            alignBucketStart(lastSyncMs)
        } else {
            null
        }
        return if (cursorStart != null) {
            maxOf(clearedStart, cursorStart, retentionStart)
        } else {
            maxOf(clearedStart, retentionStart)
        }
    }

    /** Aligns a timestamp to the start of its 2-hour usage bucket. */
    fun alignBucketStart(
        timestampMs: Long,
        bucketMs: Long = UsageAggregator.DEFAULT_BUCKET_MS,
    ): Long = UsageAggregator.alignBucketStart(timestampMs, bucketMs)

    /**
     * Keeps a system-reported timestamp inside the queried window. The collector replaces a
     * whole bucket on write, so a bucket older than the window would overwrite already stored
     * rows with a partial read and lose bytes.
     */
    fun clampToWindow(timestampMs: Long, windowStartMs: Long): Long =
        if (timestampMs < windowStartMs) windowStartMs else timestampMs

    data class Slice(val startMs: Long, val endMs: Long)

    /**
     * Splits `[startMs, nowMs)` into bucket-aligned slices, bounded by [maxSlices] so an
     * unbounded number of system queries can never happen.
     */
    fun slices(
        startMs: Long,
        nowMs: Long,
        bucketMs: Long = UsageAggregator.DEFAULT_BUCKET_MS,
        maxSlices: Int = MAX_SUMMARY_SLICES,
    ): List<Slice> {
        if (startMs >= nowMs || bucketMs <= 0L || maxSlices <= 0) return emptyList()
        val result = ArrayList<Slice>()
        var bucketStart = alignBucketStart(startMs, bucketMs)
        while (bucketStart < nowMs && result.size < maxSlices) {
            val from = maxOf(bucketStart, startMs)
            val bucketEnd = if (bucketStart > Long.MAX_VALUE - bucketMs) {
                Long.MAX_VALUE
            } else {
                bucketStart + bucketMs
            }
            val to = minOf(bucketEnd, nowMs)
            if (from < to) result += Slice(from, to)
            if (bucketEnd == Long.MAX_VALUE) break
            bucketStart = bucketEnd
        }
        return result
    }

    data class BucketShare(
        val alignedBucketStart: Long,
        val overlapMs: Long,
        val totalSpanMs: Long,
    )

    /**
     * Distributes a system NetworkStats bucket `[bucketStartMs, bucketEndMs)` across fixed
     * [bucketMs] UTC buckets inside `[windowStartMs, windowEndMs)`, preventing double-counting
     * across 2-hour boundaries when kernel buckets are not UTC-aligned.
     */
    fun prorateToBuckets(
        bucketStartMs: Long,
        bucketEndMs: Long,
        windowStartMs: Long,
        windowEndMs: Long,
        bucketMs: Long = UsageAggregator.DEFAULT_BUCKET_MS,
    ): List<BucketShare> {
        if (windowEndMs <= windowStartMs || bucketMs <= 0L) return emptyList()
        if (bucketStartMs <= 0L || bucketEndMs <= bucketStartMs) {
            val clamped = clampToWindow(maxOf(bucketStartMs, 0L), windowStartMs)
            if (clamped >= windowEndMs) return emptyList()
            return listOf(BucketShare(alignBucketStart(clamped, bucketMs), 1L, 1L))
        }
        val effectiveEnd = minOf(bucketEndMs, windowEndMs)
        if (effectiveEnd <= windowStartMs || effectiveEnd <= bucketStartMs) return emptyList()
        val totalSpan = effectiveEnd - bucketStartMs
        val from = maxOf(bucketStartMs, windowStartMs)
        val shares = ArrayList<BucketShare>()
        var aligned = alignBucketStart(from, bucketMs)
        while (aligned < effectiveEnd) {
            val nextAligned = if (aligned > Long.MAX_VALUE - bucketMs) Long.MAX_VALUE else aligned + bucketMs
            val overlapStart = maxOf(from, aligned)
            val overlapEnd = minOf(effectiveEnd, nextAligned)
            val overlap = overlapEnd - overlapStart
            if (overlap > 0L) {
                shares += BucketShare(alignedBucketStart = aligned, overlapMs = overlap, totalSpanMs = totalSpan)
            }
            if (nextAligned == Long.MAX_VALUE) break
            aligned = nextAligned
        }
        return shares
    }
}
