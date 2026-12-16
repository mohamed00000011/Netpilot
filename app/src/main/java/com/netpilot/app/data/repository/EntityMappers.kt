package com.netpilot.app.data.repository

import com.netpilot.app.data.local.db.entities.AnomalyEventEntity
import com.netpilot.app.data.local.db.entities.AppLastSeenEntity
import com.netpilot.app.data.local.db.entities.DataPackageEntity
import com.netpilot.app.data.local.db.entities.FirewallRuleEntity
import com.netpilot.app.data.local.db.entities.UsageSnapshotEntity
import com.netpilot.app.domain.model.AnomalyEvent
import com.netpilot.app.domain.model.DataPackage
import com.netpilot.app.domain.model.FirewallRule
import com.netpilot.app.domain.model.NetworkType
import com.netpilot.app.domain.model.UsageSnapshotRecord

fun UsageSnapshotRecord.toEntity(): UsageSnapshotEntity = UsageSnapshotEntity(
    bucketStart = bucketStart,
    packageName = packageName,
    uid = uid,
    networkType = networkType.name,
    networkIdentifier = networkIdentifier,
    rxForegroundBytes = rxForegroundBytes,
    txForegroundBytes = txForegroundBytes,
    rxBackgroundBytes = rxBackgroundBytes,
    txBackgroundBytes = txBackgroundBytes,
)

fun UsageSnapshotEntity.toDomain(): UsageSnapshotRecord = UsageSnapshotRecord(
    bucketStart = bucketStart,
    packageName = packageName,
    uid = uid,
    networkType = runCatching { NetworkType.valueOf(networkType) }.getOrDefault(NetworkType.WIFI),
    networkIdentifier = networkIdentifier,
    rxForegroundBytes = rxForegroundBytes,
    txForegroundBytes = txForegroundBytes,
    rxBackgroundBytes = rxBackgroundBytes,
    txBackgroundBytes = txBackgroundBytes,
)

fun DataPackageEntity.toDomain(): DataPackage = DataPackage(
    id = id,
    name = name,
    networkType = runCatching { NetworkType.valueOf(networkType) }.getOrDefault(NetworkType.MOBILE),
    networkIdentifier = networkIdentifier,
    limitBytes = limitBytes,
    initialUsedBytes = initialUsedBytes,
    cycleStartDay = cycleStartDay,
    alertThresholds = parseThresholds(alertThresholds),
    cycleResetAt = cycleResetAt,
    trackedDeltaBytes = trackedDeltaBytes,
    trackedCycleKey = trackedCycleKey,
    isActive = isActive,
    createdAt = createdAt,
)

fun DataPackage.toEntity(): DataPackageEntity = DataPackageEntity(
    id = id,
    name = name,
    networkType = networkType.name,
    networkIdentifier = networkIdentifier,
    limitBytes = limitBytes,
    initialUsedBytes = initialUsedBytes,
    cycleStartDay = cycleStartDay,
    alertThresholds = alertThresholds.joinToString(","),
    cycleResetAt = cycleResetAt,
    trackedDeltaBytes = trackedDeltaBytes,
    trackedCycleKey = trackedCycleKey,
    isActive = isActive,
    createdAt = createdAt,
)

fun FirewallRuleEntity.toDomain(): FirewallRule = FirewallRule(
    packageName = packageName,
    uid = uid,
    allowWifi = allowWifi,
    allowMobile = allowMobile,
    blockBackground = blockBackground,
    whitelistAllowed = whitelistAllowed,
    isSystemApp = isSystemApp,
    updatedAt = updatedAt,
)

fun FirewallRule.toEntity(): FirewallRuleEntity = FirewallRuleEntity(
    packageName = packageName,
    uid = uid,
    allowWifi = allowWifi,
    allowMobile = allowMobile,
    blockBackground = blockBackground,
    whitelistAllowed = whitelistAllowed,
    isSystemApp = isSystemApp,
    updatedAt = updatedAt,
)

fun AnomalyEventEntity.toDomain(): AnomalyEvent = AnomalyEvent(
    packageName = packageName,
    detectedAt = detectedAt,
    windowBytes = windowBytes,
    baselineHourlyAvgBytes = baselineHourlyAvgBytes,
    ratio = ratio,
)

fun AnomalyEvent.toEntity(): AnomalyEventEntity = AnomalyEventEntity(
    packageName = packageName,
    detectedAt = detectedAt,
    windowBytes = windowBytes,
    baselineHourlyAvgBytes = baselineHourlyAvgBytes,
    ratio = ratio,
)

fun AppLastSeenEntity.toDomainLastConnectedAt(): Long = lastConnectedAt

private fun parseThresholds(raw: String): List<Int> =
    raw.split(",").mapNotNull { it.trim().toIntOrNull() }
