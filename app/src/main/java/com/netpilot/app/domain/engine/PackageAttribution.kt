package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.DataPackage
import com.netpilot.app.domain.model.NetworkType
import com.netpilot.app.domain.model.UsageSnapshotRecord
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToLong

/**
 * Pure rules that map usage snapshots to a data package.
 * A package with no networkIdentifier covers all networks of its type.
 */
object PackageAttribution {

    fun matches(
        pkg: DataPackage,
        networkType: NetworkType,
        networkIdentifier: String,
    ): Boolean {
        if (pkg.networkType != networkType) return false
        val pkgIdentifier = pkg.networkIdentifier.orEmpty()
        return pkgIdentifier.isEmpty() || pkgIdentifier == networkIdentifier
    }

    fun matches(pkg: DataPackage, record: UsageSnapshotRecord): Boolean =
        matches(pkg, record.networkType, record.networkIdentifier)

    fun sumBytes(
        pkg: DataPackage,
        records: List<UsageSnapshotRecord>,
        cycleStartMs: Long,
        nowMs: Long,
        cycleResetAt: Long? = pkg.cycleResetAt,
        createdAt: Long = pkg.createdAt,
    ): Long {
        val effectiveStartMs = effectiveStartMs(
            cycleStartMs = cycleStartMs,
            cycleResetAt = cycleResetAt,
            createdAt = createdAt,
        )
        if (nowMs <= effectiveStartMs) return 0L
        val bucketMs = UsageAggregator.DEFAULT_BUCKET_MS
        var total = 0L
        for (record in records) {
            if (record.bucketStart >= nowMs) continue
            // Never count the device-wide aggregate row alongside per-app rows.
            if (record.uid == UsageSampleReconciler.UID_ALL || record.packageName == "uid:-1") continue
            if (!matches(pkg, record)) continue
            val bucketEnd = if (record.bucketStart > Long.MAX_VALUE - bucketMs) {
                Long.MAX_VALUE
            } else {
                record.bucketStart + bucketMs
            }
            val dataEnd = minOf(bucketEnd, nowMs)
            if (dataEnd <= effectiveStartMs) continue
            val add = if (record.bucketStart >= effectiveStartMs) {
                record.totalBytes.coerceAtLeast(0L)
            } else {
                // The bucket straddles effectiveStartMs (and possibly nowMs): count the share
                // of its observable span [bucketStart, dataEnd) that falls inside [effectiveStartMs, dataEnd).
                val span = dataEnd - record.bucketStart
                val overlap = dataEnd - effectiveStartMs
                if (overlap <= 0L || span <= 0L) {
                    0L
                } else if (overlap >= span) {
                    record.totalBytes.coerceAtLeast(0L)
                } else {
                    (record.totalBytes.coerceAtLeast(0L).toDouble() * overlap.toDouble() / span.toDouble()).roundToLong()
                }
            }
            total = if (total > Long.MAX_VALUE - add) Long.MAX_VALUE else total + add
        }
        return total
    }

    /**
     * Package creation is aligned down to the start of its 2-hour bucket so the current
     * bucket is counted immediately. A manual cycle reset is kept EXACT: aligning it down
     * would instantly re-add up to two hours of usage the user just discarded, making the
     * counter jump back to the pre-reset value. [sumBytes] already weights a straddling
     * bucket by the share of its span that falls after the effective start.
     */
    fun effectiveStartMs(
        cycleStartMs: Long,
        cycleResetAt: Long?,
        createdAt: Long,
    ): Long {
        val alignedCreatedAt = UsageAggregator.alignBucketStart(createdAt)
        val resetAt = cycleResetAt?.coerceAtLeast(0L) ?: 0L
        return maxOf(cycleStartMs, resetAt, alignedCreatedAt)
    }

    fun cycleStartMs(
        pkg: DataPackage,
        nowMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Long {
        val today = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
        val (start, _) = PackageCalculator.currentCycle(today, pkg.cycleStartDay)
        return start.atStartOfDay(zoneId).toInstant().toEpochMilli()
    }
}
