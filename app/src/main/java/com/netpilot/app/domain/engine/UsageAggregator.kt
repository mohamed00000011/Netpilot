package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.NetworkType
import com.netpilot.app.domain.model.UsageSnapshotRecord

/**
 * Pure aggregation of raw usage samples into bucket-aligned snapshot records.
 * Samples with the same (uid, packageName, networkType, networkIdentifier, aligned bucket)
 * are merged. Foreground and default states go to foreground bytes (docs/02-requirements.md MON-09).
 */
object UsageAggregator {

    const val DEFAULT_BUCKET_MS = 2L * 60 * 60 * 1000 // 2 hours

    data class RawUsageSample(
        val uid: Int,
        val packageName: String,
        val networkType: NetworkType,
        val networkIdentifier: String,
        val timestampMs: Long,
        val isBackground: Boolean,
        val rxBytes: Long,
        val txBytes: Long,
    )

    private data class AggregateKey(
        val uid: Int,
        val packageName: String,
        val networkType: NetworkType,
        val networkIdentifier: String,
        val bucketStart: Long,
    )

    private class MutableTotals {
        var rxForeground = 0L
        var txForeground = 0L
        var rxBackground = 0L
        var txBackground = 0L
    }

    fun alignBucketStart(timestampMs: Long, bucketMs: Long = DEFAULT_BUCKET_MS): Long {
        require(bucketMs > 0) { "bucketMs must be positive" }
        return Math.floorDiv(timestampMs, bucketMs) * bucketMs
    }

    fun alignToBucket(timestampMs: Long, bucketMs: Long = DEFAULT_BUCKET_MS): Long =
        alignBucketStart(timestampMs, bucketMs)

    fun aggregate(
        samples: List<RawUsageSample>,
        bucketMs: Long = DEFAULT_BUCKET_MS,
    ): List<UsageSnapshotRecord> {
        val map = LinkedHashMap<AggregateKey, MutableTotals>()
        for (sample in samples) {
            val rx = sample.rxBytes.coerceAtLeast(0L)
            val tx = sample.txBytes.coerceAtLeast(0L)
            if (rx == 0L && tx == 0L) continue
            val key = AggregateKey(
                uid = sample.uid,
                packageName = sample.packageName,
                networkType = sample.networkType,
                networkIdentifier = sample.networkIdentifier,
                bucketStart = alignBucketStart(sample.timestampMs, bucketMs),
            )
            val totals = map.getOrPut(key) { MutableTotals() }
            if (sample.isBackground) {
                totals.rxBackground = safeAdd(totals.rxBackground, rx)
                totals.txBackground = safeAdd(totals.txBackground, tx)
            } else {
                totals.rxForeground = safeAdd(totals.rxForeground, rx)
                totals.txForeground = safeAdd(totals.txForeground, tx)
            }
        }
        return map.map { (key, totals) ->
            UsageSnapshotRecord(
                bucketStart = key.bucketStart,
                packageName = key.packageName,
                uid = key.uid,
                networkType = key.networkType,
                networkIdentifier = key.networkIdentifier,
                rxForegroundBytes = totals.rxForeground,
                txForegroundBytes = totals.txForeground,
                rxBackgroundBytes = totals.rxBackground,
                txBackgroundBytes = totals.txBackground,
            )
        }
    }

    /** Aggregates several snapshot records into one summary per package key. */
    fun mergeByPackage(records: List<UsageSnapshotRecord>): List<UsageSnapshotRecord> {
        val map = LinkedHashMap<String, UsageSnapshotRecord>()
        for (record in records) {
            val existing = map[record.packageName]
            map[record.packageName] = if (existing == null) {
                record.copy(
                    rxForegroundBytes = record.rxForegroundBytes.coerceAtLeast(0L),
                    txForegroundBytes = record.txForegroundBytes.coerceAtLeast(0L),
                    rxBackgroundBytes = record.rxBackgroundBytes.coerceAtLeast(0L),
                    txBackgroundBytes = record.txBackgroundBytes.coerceAtLeast(0L),
                )
            } else {
                existing.copy(
                    rxForegroundBytes = safeAdd(existing.rxForegroundBytes, record.rxForegroundBytes.coerceAtLeast(0L)),
                    txForegroundBytes = safeAdd(existing.txForegroundBytes, record.txForegroundBytes.coerceAtLeast(0L)),
                    rxBackgroundBytes = safeAdd(existing.rxBackgroundBytes, record.rxBackgroundBytes.coerceAtLeast(0L)),
                    txBackgroundBytes = safeAdd(existing.txBackgroundBytes, record.txBackgroundBytes.coerceAtLeast(0L)),
                )
            }
        }
        return map.values.toList()
    }

    private fun safeAdd(a: Long, b: Long): Long =
        if (a > Long.MAX_VALUE - b) Long.MAX_VALUE else a + b
}
