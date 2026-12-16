package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.DataPackage
import com.netpilot.app.domain.model.NetworkType
import com.netpilot.app.domain.model.UsageSnapshotRecord
import java.time.Instant
import java.time.ZoneId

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
        val effectiveStartMs = maxOf(cycleStartMs, cycleResetAt ?: 0L, createdAt)
        return records
            .filter { it.bucketStart >= effectiveStartMs && it.bucketStart < nowMs && matches(pkg, it) }
            .sumOf { it.totalBytes }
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
