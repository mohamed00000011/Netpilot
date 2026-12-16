package com.netpilot.app.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.netpilot.app.data.local.db.entities.UsageSnapshotEntity
import kotlinx.coroutines.flow.Flow

data class AppUsageAggregate(
    val packageName: String,
    val uid: Int,
    val rxBytes: Long,
    val txBytes: Long,
    val foregroundBytes: Long,
    val backgroundBytes: Long,
)

@Dao
interface UsageSnapshotDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(record: UsageSnapshotEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(records: List<UsageSnapshotEntity>)

    @Query("SELECT * FROM usage_snapshots WHERE bucketStart >= :startMs AND bucketStart < :endMs ORDER BY bucketStart")
    suspend fun getBetween(startMs: Long, endMs: Long): List<UsageSnapshotEntity>

    @Query(
        "SELECT packageName, uid, " +
            "SUM(rxForegroundBytes + rxBackgroundBytes) AS rxBytes, " +
            "SUM(txForegroundBytes + txBackgroundBytes) AS txBytes, " +
            "SUM(rxForegroundBytes + txForegroundBytes) AS foregroundBytes, " +
            "SUM(rxBackgroundBytes + txBackgroundBytes) AS backgroundBytes " +
            "FROM usage_snapshots " +
            "WHERE bucketStart >= :startMs AND bucketStart < :endMs " +
            "AND (:networkType IS NULL OR networkType = :networkType) " +
            "GROUP BY packageName, uid",
    )
    suspend fun aggregateBetween(
        startMs: Long,
        endMs: Long,
        networkType: String?,
    ): List<AppUsageAggregate>

    @Query("SELECT * FROM usage_snapshots WHERE bucketStart >= :startMs AND bucketStart < :endMs AND networkType = :networkType ORDER BY bucketStart")
    suspend fun getBetweenByNetwork(startMs: Long, endMs: Long, networkType: String): List<UsageSnapshotEntity>

    @Query("SELECT COALESCE(SUM(rxForegroundBytes + txForegroundBytes + rxBackgroundBytes + txBackgroundBytes), 0) FROM usage_snapshots WHERE packageName = :packageName AND bucketStart >= :startMs AND bucketStart < :endMs")
    suspend fun getTotalBytesForPackage(packageName: String, startMs: Long, endMs: Long): Long

    @Query("SELECT * FROM usage_snapshots WHERE bucketStart >= :startMs AND bucketStart < :endMs AND packageName = :packageName ORDER BY bucketStart")
    fun observePackageBetween(packageName: String, startMs: Long, endMs: Long): Flow<List<UsageSnapshotEntity>>

    @Query("DELETE FROM usage_snapshots WHERE bucketStart < :cutoffMs")
    suspend fun deleteOlderThan(cutoffMs: Long)

    @Query("DELETE FROM usage_snapshots")
    suspend fun deleteAll()
}
