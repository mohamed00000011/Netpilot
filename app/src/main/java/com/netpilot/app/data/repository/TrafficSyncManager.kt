package com.netpilot.app.data.repository

import android.content.Context
import android.net.TrafficStats
import android.os.SystemClock
import androidx.room.withTransaction
import com.netpilot.app.data.local.db.NetpilotDatabase
import com.netpilot.app.data.local.db.entities.AppLastSeenEntity
import com.netpilot.app.data.local.db.entities.TrafficSyncCursorEntity
import com.netpilot.app.data.system.AppCatalogProvider
import com.netpilot.app.data.system.SystemUsageCollector
import com.netpilot.app.domain.engine.AnomalyDetector
import com.netpilot.app.domain.engine.PackageAttribution
import com.netpilot.app.domain.engine.PackageCalculator
import com.netpilot.app.domain.engine.UsageAggregator
import com.netpilot.app.domain.model.NetworkType
import com.netpilot.app.domain.repository.SettingsRepository
import com.netpilot.app.domain.repository.UsageRepository
import com.netpilot.app.service.notification.NotificationHelper
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Single write path for usage history (docs/04-architecture.md).
 * - Guarded by syncMutex to prevent double counting or overlapping writes.
 * - Upserts bucket-aligned snapshots into usage_snapshots.
 * - Updates app_last_seen (firstSeenAt, lastAnomalyAlertAt), anomaly detection,
 *   active package tracked deltas, sync cursors and retention cleanup.
 */
class TrafficSyncManager(
    context: Context,
    private val database: NetpilotDatabase,
    private val settingsRepository: SettingsRepository,
    private val usageRepository: UsageRepository,
    private val systemUsageCollector: SystemUsageCollector,
    private val appCatalogProvider: AppCatalogProvider,
    private val notificationHelper: NotificationHelper,
    private val nowProvider: () -> Long = System::currentTimeMillis,
    private val elapsedRealtimeProvider: () -> Long = SystemClock::elapsedRealtime,
) {
    data class SyncResult(
        val recordCount: Int,
        val syncedAtMs: Long,
    )

    val syncMutex = Mutex()

    private val snapshotDao get() = database.usageSnapshotDao()
    private val lastSeenDao get() = database.appLastSeenDao()
    private val packageDao get() = database.dataPackageDao()
    private val cursorDao get() = database.trafficSyncCursorDao()
    private val anomalyDao get() = database.anomalyEventDao()
    private val alertLogDao get() = database.packageAlertLogDao()
    private val packageAlertEvaluator = PackageAlertEvaluator(alertLogDao)

    @Suppress("unused")
    private val appContext = context.applicationContext

    suspend fun sync(): SyncResult = syncMutex.withLock {
        val now = nowProvider()
        val clearedAt = settingsRepository.logsClearedAtMs.first()
        val cursors = cursorDao.getAll().associateBy { it.cursorKey }
        val lastSyncByNetwork = mapOf(
            NetworkType.WIFI to cursors[KEY_TOTAL_WIFI]?.updatedAt,
            NetworkType.MOBILE to cursors[KEY_TOTAL_MOBILE]?.updatedAt,
        )

        val records = systemUsageCollector.collect(clearedAt, lastSyncByNetwork, now)
        usageRepository.upsertSnapshots(records)

        updateLastSeen(records, now)
        if (settingsRepository.anomalyAlertsEnabled.first()) {
            detectAnomalies(now)
        }
        updateTrackedPackages(now)
        updateCursors(now)
        cleanupRetention(now)

        SyncResult(recordCount = records.size, syncedAtMs = now)
    }

    /** Clears all usage logs under syncMutex but keeps firewall rules and package definitions. */
    suspend fun deleteAllUsageLogs() = syncMutex.withLock {
        val now = nowProvider()
        database.withTransaction {
            usageRepository.clearAllUsageLogs()
        }
        settingsRepository.setLogsClearedAtMs(now)
    }

    suspend fun cleanupRetention(nowMs: Long) {
        val cutoffSnapshots = nowMs - RETENTION_DAYS * DAY_MS
        snapshotDao.deleteOlderThan(cutoffSnapshots)
        anomalyDao.deleteOlderThan(cutoffSnapshots)
        alertLogDao.deleteOlderThan(nowMs - ALERT_LOG_RETENTION_DAYS * DAY_MS)
    }

    private suspend fun updateLastSeen(
        records: List<com.netpilot.app.domain.model.UsageSnapshotRecord>,
        nowMs: Long,
    ) {
        if (records.isEmpty()) return
        val grouped = records.groupBy { it.packageName }
        for ((packageName, list) in grouped) {
            val latestEnd = list.maxOf { minOf(it.bucketStart + UsageAggregator.DEFAULT_BUCKET_MS, nowMs) }
            val earliestBucket = list.minOf { it.bucketStart }
            val existing = lastSeenDao.get(packageName)
            val lastConnected = maxOf(existing?.lastConnectedAt ?: 0L, latestEnd)
            val firstSeen = if (existing != null) {
                if (existing.firstSeenAt > 0L) minOf(existing.firstSeenAt, earliestBucket) else earliestBucket
            } else {
                earliestBucket
            }
            val source = if (existing?.source == SOURCE_VPN_EXACT && existing.lastConnectedAt >= latestEnd) {
                SOURCE_VPN_EXACT
            } else {
                SOURCE_SYSTEM_BUCKET
            }
            lastSeenDao.upsert(
                AppLastSeenEntity(
                    packageName = packageName,
                    lastConnectedAt = lastConnected,
                    source = source,
                    firstSeenAt = firstSeen,
                    lastAnomalyAlertAt = existing?.lastAnomalyAlertAt,
                ),
            )
        }
    }

    private suspend fun detectAnomalies(nowMs: Long) {
        val windowStart = nowMs - HOUR_MS
        val baselineStart = windowStart - SEVEN_DAYS_MS
        val lastHourRows = snapshotDao.aggregateBetween(windowStart, nowMs, null)
        for (row in lastHourRows) {
            val lastHourBytes = row.rxBytes + row.txBytes
            if (lastHourBytes <= AnomalyDetector.MIN_WINDOW_BYTES) continue
            val lastSeen = lastSeenDao.get(row.packageName) ?: continue
            val baselineTotal = snapshotDao.getTotalBytesForPackage(row.packageName, baselineStart, windowStart)
            val baselineHourlyAvg = baselineTotal.toDouble() / 168.0
            val event = AnomalyDetector.detect(
                packageName = row.packageName,
                windowBytes = lastHourBytes,
                baselineHourlyAvgBytes = baselineHourlyAvg,
                firstSeenAt = lastSeen.firstSeenAt,
                lastAnomalyAlertAt = lastSeen.lastAnomalyAlertAt,
                nowMs = nowMs,
            ) ?: continue
            anomalyDao.insert(event.toEntity())
            lastSeenDao.setLastAnomalyAlertAt(row.packageName, nowMs)
            val identity = appCatalogProvider.identityFor(row.packageName, row.uid)
            notificationHelper.notifyAnomaly(identity.label, event)
        }
    }

    private suspend fun updateTrackedPackages(nowMs: Long) {
        val activePackages = packageDao.getActive()
        val alertsEnabled = settingsRepository.packageAlertsEnabled.first()
        for (entity in activePackages) {
            val pkg = entity.toDomain()
            val forecast = PackageCalculator.calculate(pkg, nowMs)
            val cycleStartMs = PackageAttribution.cycleStartMs(pkg, nowMs)
            val effectiveStart = maxOf(cycleStartMs, pkg.cycleResetAt ?: 0L, pkg.createdAt)
            val snapshots = snapshotDao.getBetween(effectiveStart, nowMs + 1L).map { it.toDomain() }
            val tracked = PackageAttribution.sumBytes(
                pkg = pkg,
                records = snapshots,
                cycleStartMs = cycleStartMs,
                nowMs = nowMs + 1L,
            )
            packageDao.updateTrackedDelta(pkg.id, tracked, forecast.cycleKey)
            val updatedPkg = pkg.copy(
                trackedDeltaBytes = tracked,
                trackedCycleKey = forecast.cycleKey,
            )
            val triggers = packageAlertEvaluator.evaluate(
                pkg = updatedPkg,
                alertsEnabled = alertsEnabled,
                nowMs = nowMs,
            )
            for (trigger in triggers) {
                notificationHelper.notifyPackageAlert(
                    packageId = trigger.packageId,
                    packageName = trigger.packageName,
                    thresholdPercent = trigger.thresholdPercent,
                    usedBytes = trigger.usedBytes,
                    limitBytes = trigger.limitBytes,
                )
            }
        }
    }

    private suspend fun updateCursors(nowMs: Long) {
        val elapsed = elapsedRealtimeProvider()
        val totalRx = TrafficStats.getTotalRxBytes().coerceAtLeast(0L)
        val totalTx = TrafficStats.getTotalTxBytes().coerceAtLeast(0L)
        for (key in listOf(KEY_TOTAL_WIFI, KEY_TOTAL_MOBILE)) {
            cursorDao.upsert(
                TrafficSyncCursorEntity(
                    cursorKey = key,
                    lastCumulativeRx = totalRx,
                    lastCumulativeTx = totalTx,
                    lastElapsedRealtimeMs = elapsed,
                    updatedAt = nowMs,
                ),
            )
        }
    }

    companion object {
        const val KEY_TOTAL_WIFI = "TOTAL_WIFI"
        const val KEY_TOTAL_MOBILE = "TOTAL_MOBILE"
        const val SOURCE_SYSTEM_BUCKET = "SYSTEM_BUCKET"
        const val SOURCE_VPN_EXACT = "VPN_EXACT"
        const val RETENTION_DAYS = 90L
        const val ALERT_LOG_RETENTION_DAYS = 180L
        private const val DAY_MS = 24L * 60 * 60 * 1000
        private const val HOUR_MS = 60L * 60 * 1000
        private const val SEVEN_DAYS_MS = 7L * DAY_MS
    }
}
