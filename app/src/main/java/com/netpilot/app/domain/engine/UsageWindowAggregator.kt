package com.netpilot.app.domain.engine

import kotlin.math.roundToLong

/**
 * Aggregates stored 2-hour usage buckets into a per-package summary for an arbitrary window
 * `[windowStartMs, windowEndMs)` (docs/07-database-privacy.md).
 *
 * - A bucket fully inside the window counts with all its bytes (exact).
 * - A bucket that straddles a window boundary is weighted by the share of its data span
 *   that overlaps the window. A bucket that is still running at `windowEndMs` only holds
 *   data up to `windowEndMs`, so it counts fully when the whole bucket start is inside the
 *   window instead of being divided by a full 2-hour span.
 * - Rows are grouped by `packageName` (uid = smallest uid seen) so each app has one key.
 */
object UsageWindowAggregator {

    data class Row(
        val bucketStart: Long,
        val packageName: String,
        val uid: Int,
        val rxForegroundBytes: Long,
        val txForegroundBytes: Long,
        val rxBackgroundBytes: Long,
        val txBackgroundBytes: Long,
    )

    data class PackageTotals(
        val packageName: String,
        val uid: Int,
        val rxBytes: Long,
        val txBytes: Long,
        val foregroundBytes: Long,
        val backgroundBytes: Long,
    ) {
        val totalBytes: Long
            get() = if (rxBytes > Long.MAX_VALUE - txBytes) Long.MAX_VALUE else rxBytes + txBytes
    }

    private class Accumulator(var uid: Int) {
        var rx = 0L
        var tx = 0L
        var foreground = 0L
        var background = 0L
    }

    fun aggregate(
        rows: List<Row>,
        windowStartMs: Long,
        windowEndMs: Long,
        bucketMs: Long = UsageAggregator.DEFAULT_BUCKET_MS,
        nowMs: Long = windowEndMs,
    ): List<PackageTotals> {
        if (windowEndMs <= windowStartMs || bucketMs <= 0L) return emptyList()
        val totals = LinkedHashMap<String, Accumulator>()
        for (row in rows) {
            val bucketEnd = if (row.bucketStart > Long.MAX_VALUE - bucketMs) {
                Long.MAX_VALUE
            } else {
                row.bucketStart + bucketMs
            }
            // Observable data span of this bucket ends at min(bucketEnd, nowMs).
            // Overlap with the queried window ends at min(dataEnd, windowEndMs), preventing
            // historical windows ending mid-bucket from counting 100% of a completed bucket.
            val dataEnd = minOf(bucketEnd, nowMs)
            val overlapEnd = minOf(dataEnd, windowEndMs)
            val overlapStart = maxOf(row.bucketStart, windowStartMs)
            val overlap = overlapEnd - overlapStart
            if (overlap <= 0L) continue
            val span = dataEnd - row.bucketStart
            if (span <= 0L) continue
            val rxFg = row.rxForegroundBytes.coerceAtLeast(0L)
            val txFg = row.txForegroundBytes.coerceAtLeast(0L)
            val rxBg = row.rxBackgroundBytes.coerceAtLeast(0L)
            val txBg = row.txBackgroundBytes.coerceAtLeast(0L)
            val rx = weight(ByteTotals.addSaturated(rxFg, rxBg), overlap, span)
            val tx = weight(ByteTotals.addSaturated(txFg, txBg), overlap, span)
            val foreground = weight(ByteTotals.addSaturated(rxFg, txFg), overlap, span)
            val background = weight(ByteTotals.addSaturated(rxBg, txBg), overlap, span)
            if (rx == 0L && tx == 0L && foreground == 0L && background == 0L) continue

            val acc = totals[row.packageName]
            if (acc == null) {
                totals[row.packageName] = Accumulator(row.uid).apply {
                    this.rx = rx
                    this.tx = tx
                    this.foreground = foreground
                    this.background = background
                }
            } else {
                if (row.uid < acc.uid) acc.uid = row.uid
                acc.rx = ByteTotals.addSaturated(acc.rx, rx)
                acc.tx = ByteTotals.addSaturated(acc.tx, tx)
                acc.foreground = ByteTotals.addSaturated(acc.foreground, foreground)
                acc.background = ByteTotals.addSaturated(acc.background, background)
            }
        }
        return totals.map { (packageName, acc) ->
            PackageTotals(
                packageName = packageName,
                uid = acc.uid,
                rxBytes = acc.rx,
                txBytes = acc.tx,
                foregroundBytes = acc.foreground,
                backgroundBytes = acc.background,
            )
        }.sortedWith(compareByDescending<PackageTotals> { it.totalBytes }.thenBy { it.packageName })
    }

    /** Scales [bytes] by `overlap / span`; returns all bytes when the whole span is covered. */
    fun weight(bytes: Long, overlap: Long, span: Long): Long {
        if (bytes <= 0L || overlap <= 0L || span <= 0L) return 0L
        if (overlap >= span) return bytes
        return (bytes.toDouble() * overlap.toDouble() / span.toDouble()).roundToLong()
    }
}
