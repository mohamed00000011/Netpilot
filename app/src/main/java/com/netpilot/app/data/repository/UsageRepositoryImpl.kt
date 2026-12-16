package com.netpilot.app.data.repository

import android.os.Build
import androidx.room.withTransaction
import com.netpilot.app.data.local.db.NetpilotDatabase
import com.netpilot.app.data.local.db.entities.AppLastSeenEntity
import com.netpilot.app.domain.engine.UsageAggregator
import com.netpilot.app.domain.engine.UsageWindowAggregator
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
    private val perSimMobileBuckets: Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q,
) : UsageRepository {

    private val snapshotDao = database.usageSnapshotDao()
    private val lastSeenDao = database.appLastSeenDao()

    override suspend fun upsertSnapshots(records: List<UsageSnapshotRecord>) {
        if (records.isEmpty()) return
        // When querying with subscriberId = null (Wi-Fi always, Mobile on API 29+), Android returns
        // device-wide totals for the networkType, so replace all identifiers in that bucket to
        // prevent SSID/SIM switches from double-counting. On API 26-28 per-SIM reads ("SUB_*")
        // stay separated by networkIdentifier.
        val typeBuckets = LinkedHashSet<Pair<String, Long>>()
        val identifierBuckets = LinkedHashSet<Triple<String, String, Long>>()
        for (record in records) {
            val typeName = record.networkType.name
            val usePerIdentifier = record.networkType == NetworkType.MOBILE &&
                perSimMobileBuckets &&
                record.networkIdentifier.startsWith("SUB_")
            if (usePerIdentifier) {
                identifierBuckets += Triple(typeName, record.networkIdentifier, record.bucketStart)
            } else {
                typeBuckets += typeName to record.bucketStart
            }
        }
        database.withTransaction {
            for ((networkType, bucketStart) in typeBuckets) {
                snapshotDao.deleteBucketByType(networkType, bucketStart)
            }
            for ((networkType, networkIdentifier, bucketStart) in identifierBuckets) {
                snapshotDao.deleteBucket(networkType, networkIdentifier, bucketStart)
            }
            snapshotDao.upsertAll(records.map { it.toEntity() })
        }
    }

    override suspend fun queryUsage(
        startMs: Long,
        endMs: Long,
        networkType: NetworkType?,
    ): List<AppUsageSummary> {
        val bucketMs = UsageAggregator.DEFAULT_BUCKET_MS
        // Fetch the bucket that contains startMs too, so a window that starts in the middle
        // of a bucket (local midnight, sliding hour/day ranges) can weight that bucket.
        val queryStart = UsageAggregator.alignBucketStart(startMs, bucketMs)
        val rows = snapshotDao.getBetweenFiltered(queryStart, endMs, networkType?.name)
        return UsageWindowAggregator.aggregate(
            rows = rows.map { row ->
                UsageWindowAggregator.Row(
                    bucketStart = row.bucketStart,
                    packageName = row.packageName,
                    uid = row.uid,
                    rxForegroundBytes = row.rxForegroundBytes,
                    txForegroundBytes = row.txForegroundBytes,
                    rxBackgroundBytes = row.rxBackgroundBytes,
                    txBackgroundBytes = row.txBackgroundBytes,
                )
            },
            windowStartMs = startMs,
            windowEndMs = endMs,
            bucketMs = bucketMs,
        ).map { totals ->
            AppUsageSummary(
                packageName = totals.packageName,
                uid = totals.uid,
                rxBytes = totals.rxBytes,
                txBytes = totals.txBytes,
                foregroundBytes = totals.foregroundBytes,
                backgroundBytes = totals.backgroundBytes,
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
