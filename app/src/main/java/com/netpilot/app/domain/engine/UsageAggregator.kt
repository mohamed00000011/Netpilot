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

    fun alignToBucket(timestampMs: Long, bucketMs: Long = DEFAULT_BUCKET_MS): Long {
        require(bucketMs > 0) { "bucketMs must be positive" }
        return Math.floorDiv(timestampMs, bucketMs) * bucketMs
    }

    fun aggregate(
        samples: List<RawUsageSample>,
        bucketMs: Long = DEFAULT_BUCKET_MS,
    ): List<UsageSnapshotRecord> {
        val map = LinkedHashMap<AggregateKey, MutableTotals>()
        for (sample in samples) {
            if (sample.rxBytes <= 0L && sample.txBytes <= 0L) continue
            val key = AggregateKey(
                uid = sample.uid,
                packageName = sample.packageName,
                networkType = sample.networkType,
                networkIdentifier = sample.networkIdentifier,
                bucketStart = alignToBucket(sample.timestampMs, bucketMs),
            )
            val totals = map.getOrPut(key) { MutableTotals() }
            if (sample.isBackground) {
                totals.rxBackground += sample.rxBytes
                totals.txBackground += sample.txBytes
            } else {
                totals.rxForeground += sample.rxBytes
                totals.txForeground += sample.txBytes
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
                record
            } else {
                existing.copy(
                    rxForegroundBytes = existing.rxForegroundBytes + record.rxForegroundBytes,
                    txForegroundBytes = existing.txForegroundBytes + record.txForegroundBytes,
                    rxBackgroundBytes = existing.rxBackgroundBytes + record.rxBackgroundBytes,
                    txBackgroundBytes = existing.txBackgroundBytes + record.txBackgroundBytes,
                )
            }
        }
        return map.values.toList()
    }
}
