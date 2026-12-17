package com.netpilot.app.data.repository

import android.content.Context
import android.net.TrafficStats
import android.os.SystemClock
import androidx.room.withTransaction
import com.netpilot.app.NetpilotApp
import com.netpilot.app.data.local.db.NetpilotDatabase
import com.netpilot.app.data.local.db.entities.AppLastSeenEntity
import com.netpilot.app.data.local.db.entities.TrafficSyncCursorEntity
import com.netpilot.app.data.system.AppCatalogProvider
import com.netpilot.app.data.system.SystemUsageCollector
import com.netpilot.app.data.system.PermissionHelper
import com.netpilot.app.domain.engine.AnomalyBaseline
import com.netpilot.app.domain.engine.AnomalyDetector
import com.netpilot.app.domain.engine.BucketWindowEstimator
import com.netpilot.app.domain.engine.ByteTotals
import com.netpilot.app.domain.engine.PackageAttribution
import com.netpilot.app.domain.engine.PackageCalculator
import com.netpilot.app.domain.engine.UsageAggregator
import com.netpilot.app.domain.model.DisplayUnit
import com.netpilot.app.domain.model.NetworkType
import com.netpilot.app.domain.repository.SettingsRepository
import com.netpilot.app.domain.repository.UsageRepository
import com.netpilot.app.service.notification.NotificationHelper
import com.netpilot.app.service.vpn.VpnStateHolder
import com.netpilot.app.service.widget.NetpilotWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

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

    @Volatile
    private var historicalDuplicatesCleaned = false

    private val snapshotDao get() = database.usageSnapshotDao()
    private val lastSeenDao get() = database.appLastSeenDao()
    private val packageDao get() = database.dataPackageDao()
    private val cursorDao get() = database.trafficSyncCursorDao()
    private val anomalyDao get() = database.anomalyEventDao()
    private val alertLogDao get() = database.packageAlertLogDao()
    private val packageAlertEvaluator = PackageAlertEvaluator(alertLogDao)

    private val appContext = context.applicationContext

    suspend fun sync(): SyncResult = syncMutex.withLock {
        withContext(Dispatchers.IO) {
            val now = nowProvider()
            val clearedAt = settingsRepository.logsClearedAtMs.first()
            val cursors = cursorDao.getAll().associateBy { it.cursorKey }
            val lastSyncByNetwork = mapOf(
                NetworkType.WIFI to cursors[KEY_TOTAL_WIFI]?.updatedAt,
                NetworkType.MOBILE to cursors[KEY_TOTAL_MOBILE]?.updatedAt,
            )

            val collected = systemUsageCollector.collect(clearedAt, lastSyncByNetwork, now)
            val records = collected.records
            usageRepository.upsertSnapshots(records)
            snapshotDao.deleteByPackageName(UID_ALL_PACKAGE_KEY)
            if (!historicalDuplicatesCleaned) {
                snapshotDao.deleteHistoricalIdentifierDuplicates()
                historicalDuplicatesCleaned = true
            }

            val displayUnit = settingsRepository.displayUnit.first()
            updateLastSeen(records, now)
            if (settingsRepository.anomalyAlertsEnabled.first()) {
                detectAnomalies(now, displayUnit)
            }
            updateTrackedPackages(now, displayUnit)
            updateCursors(now, collected.failedNetworks)
            cleanupRetention(now)
            if (VpnStateHolder.state.value.running) {
                (appContext as? NetpilotApp)?.container?.networkSpeedCoordinator?.onNetworkChanged()
            }
            NetpilotWidgetProvider.requestUpdate(appContext)

            SyncResult(recordCount = records.size, syncedAtMs = now)
        }
    }

    /**
     * Clears all usage logs under syncMutex but keeps firewall rules and package definitions.
     * The clear timestamp is persisted before the wipe so an interrupted wipe can never make
     * the next sync re-import the history the user just deleted.
     */
    suspend fun deleteAllUsageLogs(): Boolean = syncMutex.withLock {
        withContext(NonCancellable + Dispatchers.IO) {
            val now = nowProvider()
            settingsRepository.setLogsClearedAtMs(now)
            database.withTransaction {
                usageRepository.clearAllUsageLogs()
            }
            // Verified before the mutex is released so a later sync cannot cause a false failure.
            val wiped = snapshotDao.countAll() == 0 &&
                lastSeenDao.countAll() == 0 &&
                anomalyDao.countAll() == 0 &&
                alertLogDao.countAll() == 0 &&
                cursorDao.countAll() == 0
            if (wiped) {
                NetpilotWidgetProvider.requestUpdate(appContext)
            }
            wiped
        }
    }

    suspend fun cleanupRetention(nowMs: Long) {
        val cutoffSnapshots = nowMs - RETENTION_DAYS * DAY_MS
        snapshotDao.deleteOlderThan(cutoffSnapshots)
        anomalyDao.deleteOlderThan(cutoffSnapshots)
        lastSeenDao.deleteOlderThan(cutoffSnapshots)
        alertLogDao.deleteOlderThan(nowMs - ALERT_LOG_RETENTION_DAYS * DAY_MS)
    }

    private suspend fun updateLastSeen(
        records: List<com.netpilot.app.domain.model.UsageSnapshotRecord>,
        nowMs: Long,
    ) {
        if (records.isEmpty()) return
        val grouped = records.groupBy { it.packageName }
        val existingMap = lastSeenDao.getAll().associateBy { it.packageName }
        val updates = ArrayList<AppLastSeenEntity>(grouped.size)
        for ((packageName, list) in grouped) {
            val latestEnd = list.maxOf { minOf(it.bucketStart + UsageAggregator.DEFAULT_BUCKET_MS, nowMs) }
            val earliestBucket = list.minOf { it.bucketStart }
            val existing = existingMap[packageName]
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
            updates.add(
                AppLastSeenEntity(
                    packageName = packageName,
                    lastConnectedAt = lastConnected,
                    source = source,
                    firstSeenAt = firstSeen,
                    lastAnomalyAlertAt = existing?.lastAnomalyAlertAt,
                ),
            )
        }
        database.withTransaction {
            lastSeenDao.upsertAll(updates)
        }
    }

    private suspend fun detectAnomalies(nowMs: Long, displayUnit: DisplayUnit) {
        val windowStart = nowMs - HOUR_MS
        val baselineStart = windowStart - SEVEN_DAYS_MS
        val rawRows = snapshotDao.getBetween(
            UsageAggregator.alignBucketStart(baselineStart),
            nowMs,
        )
        val uidByPackage = HashMap<String, Int>()
        val estimatorRows = rawRows.map { row ->
            val existing = uidByPackage[row.packageName]
            if (existing == null || row.uid < existing) uidByPackage[row.packageName] = row.uid
            BucketWindowEstimator.Row(
                packageName = row.packageName,
                bucketStart = row.bucketStart,
                bytes = ByteTotals.sumSaturated(
                    listOf(
                        row.rxForegroundBytes,
                        row.txForegroundBytes,
                        row.rxBackgroundBytes,
                        row.txBackgroundBytes,
                    ),
                ),
            )
        }
        // Weighted split so whole buckets are never counted on either side of the boundary
        // (docs/07-database-privacy.md, AnomalyBaseline.split).
        val split = AnomalyBaseline.split(
            rows = estimatorRows,
            lastHourStartMs = windowStart,
            nowMs = nowMs,
            baselineStartMs = baselineStart,
        )
        val lastSeenByPackage = lastSeenDao.getAll().associateBy { it.packageName }
        for ((packageName, lastHourBytes) in split.lastHourBytes) {
            if (lastHourBytes <= AnomalyDetector.MIN_WINDOW_BYTES) continue
            val lastSeen = lastSeenByPackage[packageName] ?: continue
            val baselineTotal = split.baselineBytes[packageName] ?: 0L
            val baselineHourlyAvg = baselineTotal.toDouble() / 168.0
            val event = AnomalyDetector.detect(
                packageName = packageName,
                windowBytes = lastHourBytes,
                baselineHourlyAvgBytes = baselineHourlyAvg,
                firstSeenAt = lastSeen.firstSeenAt,
                lastAnomalyAlertAt = lastSeen.lastAnomalyAlertAt,
                nowMs = nowMs,
            ) ?: continue
            val identity = appCatalogProvider.identityFor(packageName, uidByPackage[packageName] ?: 0)
            // Record the event and start the 6-hour cooldown only after the notification is
            // actually posted, matching package alerts. Without notification permission the
            // same anomaly would otherwise be inserted again on every sync.
            if (!notificationHelper.notifyAnomaly(identity.label, event, displayUnit)) continue
            withContext(NonCancellable) {
                database.withTransaction {
                    anomalyDao.insert(event.toEntity())
                    lastSeenDao.setLastAnomalyAlertAt(packageName, nowMs)
                }
            }
        }
    }

    private suspend fun updateTrackedPackages(nowMs: Long, displayUnit: DisplayUnit) {
        val activePackages = packageDao.getActive()
        if (activePackages.isEmpty()) return
        val alertsEnabled = settingsRepository.packageAlertsEnabled.first()
        val domainPackages = activePackages.map { it.toDomain() }
        val minQueryStart = domainPackages.minOf { pkg ->
            val cycleStartMs = PackageAttribution.cycleStartMs(pkg, nowMs)
            val effectiveStart = PackageAttribution.effectiveStartMs(
                cycleStartMs = cycleStartMs,
                cycleResetAt = pkg.cycleResetAt,
                createdAt = pkg.createdAt,
            )
            UsageAggregator.alignBucketStart(effectiveStart)
        }
        val allSnapshots = snapshotDao.getBetween(minQueryStart, nowMs + 1L).map { it.toDomain() }
        for (pkg in domainPackages) {
            val forecast = PackageCalculator.calculate(pkg, nowMs)
            val cycleStartMs = PackageAttribution.cycleStartMs(pkg, nowMs)
            val tracked = PackageAttribution.sumBytes(
                pkg = pkg,
                records = allSnapshots,
                cycleStartMs = cycleStartMs,
                nowMs = nowMs + 1L,
            )
            val updatedRows = packageDao.updateTrackedDelta(pkg.id, tracked, forecast.cycleKey)
            // The package was deleted while syncing: skip its alerts (no orphan FK insert).
            if (updatedRows == 0) continue
            val updatedPkg = pkg.copy(
                trackedDeltaBytes = tracked,
                trackedCycleKey = forecast.cycleKey,
            )
            val triggers = packageAlertEvaluator.evaluate(
                pkg = updatedPkg,
                alertsEnabled = alertsEnabled,
                // Without notification permission the alert could never be delivered, so the
                // threshold must stay unrecorded and fire once the user grants it.
                canNotify = PermissionHelper.hasNotificationPermission(appContext),
                nowMs = nowMs,
            )
            for (trigger in triggers) {
                // The threshold is already recorded, so the notification must not be lost
                // if the caller's coroutine is cancelled right after the write.
                withContext(NonCancellable) {
                    notificationHelper.notifyPackageAlert(
                        packageId = trigger.packageId,
                        packageName = trigger.packageName,
                        thresholdPercent = trigger.thresholdPercent,
                        usedBytes = trigger.usedBytes,
                        limitBytes = trigger.limitBytes,
                        displayUnit = displayUnit,
                    )
                }
            }
        }
    }

    private suspend fun updateCursors(nowMs: Long, failedNetworks: Set<NetworkType>) {
        val elapsed = elapsedRealtimeProvider()
        val totalRx = TrafficStats.getTotalRxBytes().coerceAtLeast(0L)
        val totalTx = TrafficStats.getTotalTxBytes().coerceAtLeast(0L)
        val cursorKeys = mapOf(
            KEY_TOTAL_WIFI to NetworkType.WIFI,
            KEY_TOTAL_MOBILE to NetworkType.MOBILE,
        )
        for ((key, type) in cursorKeys) {
            // A failed read must keep its old cursor so the next sync retries the same window.
            if (type in failedNetworks) continue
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
        const val UID_ALL_PACKAGE_KEY = "uid:-1"
        const val SOURCE_SYSTEM_BUCKET = "SYSTEM_BUCKET"
        const val SOURCE_VPN_EXACT = "VPN_EXACT"
        const val RETENTION_DAYS = 90L
        const val ALERT_LOG_RETENTION_DAYS = 180L
        private const val DAY_MS = 24L * 60 * 60 * 1000
        private const val HOUR_MS = 60L * 60 * 1000
        private const val SEVEN_DAYS_MS = 7L * DAY_MS
    }
}
