package com.netpilot.app.data.repository

import com.netpilot.app.data.local.db.NetpilotDatabase
import com.netpilot.app.data.local.db.entities.AppLastSeenEntity
import com.netpilot.app.domain.model.AppUsageSummary
import com.netpilot.app.domain.model.NetworkType
import com.netpilot.app.domain.model.UsageSnapshotRecord
import com.netpilot.app.domain.repository.UsageRepository

/**
 * Room-backed implementation of [UsageRepository].
 * networkIdentifier is always a non-null String ("" default) to keep the UNIQUE index valid.
 */
class UsageRepositoryImpl(
    private val database: NetpilotDatabase,
) : UsageRepository {

    private val snapshotDao = database.usageSnapshotDao()
    private val lastSeenDao = database.appLastSeenDao()

    override suspend fun upsertSnapshots(records: List<UsageSnapshotRecord>) {
        if (records.isEmpty()) return
        snapshotDao.upsertAll(records.map { it.toEntity() })
    }

    override suspend fun queryUsage(
        startMs: Long,
        endMs: Long,
        networkType: NetworkType?,
    ): List<AppUsageSummary> {
        return snapshotDao.aggregateBetween(startMs, endMs, networkType?.name).map { row ->
            AppUsageSummary(
                packageName = row.packageName,
                uid = row.uid,
                rxBytes = row.rxBytes,
                txBytes = row.txBytes,
                foregroundBytes = row.foregroundBytes,
                backgroundBytes = row.backgroundBytes,
            )
        }
    }

    override suspend fun getLastConnectedAt(packageName: String): Long? =
        lastSeenDao.get(packageName)?.lastConnectedAt

    override suspend fun setLastConnectedAt(packageName: String, timestampMs: Long, source: String) {
        val existing = lastSeenDao.get(packageName)
        lastSeenDao.upsert(
            AppLastSeenEntity(
                packageName = packageName,
                lastConnectedAt = timestampMs,
                source = source,
                firstSeenAt = existing?.firstSeenAt ?: timestampMs,
                lastAnomalyAlertAt = existing?.lastAnomalyAlertAt,
            ),
        )
    }

    override suspend fun clearAllUsageLogs() {
        snapshotDao.deleteAll()
        lastSeenDao.deleteAll()
        database.anomalyEventDao().deleteAll()
        database.trafficSyncCursorDao().deleteAll()
        database.packageAlertLogDao().deleteAll()
        database.dataPackageDao().resetAllTrackedDeltas()
    }
}
