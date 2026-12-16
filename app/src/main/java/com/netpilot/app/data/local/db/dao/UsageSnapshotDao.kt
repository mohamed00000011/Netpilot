package com.netpilot.app.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.netpilot.app.data.local.db.entities.UsageSnapshotEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface UsageSnapshotDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(record: UsageSnapshotEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(records: List<UsageSnapshotEntity>)

    @Query("SELECT * FROM usage_snapshots WHERE bucketStart >= :startMs AND bucketStart < :endMs ORDER BY bucketStart")
    suspend fun getBetween(startMs: Long, endMs: Long): List<UsageSnapshotEntity>

    @Query(
        "SELECT * FROM usage_snapshots " +
            "WHERE bucketStart >= :startMs AND bucketStart < :endMs " +
            "AND (:networkType IS NULL OR networkType = :networkType) " +
            "ORDER BY bucketStart",
    )
    suspend fun getBetweenFiltered(
        startMs: Long,
        endMs: Long,
        networkType: String?,
    ): List<UsageSnapshotEntity>

    @Query("SELECT * FROM usage_snapshots WHERE bucketStart >= :startMs AND bucketStart < :endMs AND networkType = :networkType ORDER BY bucketStart")
    suspend fun getBetweenByNetwork(startMs: Long, endMs: Long, networkType: String): List<UsageSnapshotEntity>

    @Query("SELECT COALESCE(SUM(rxForegroundBytes + txForegroundBytes + rxBackgroundBytes + txBackgroundBytes), 0) FROM usage_snapshots WHERE packageName = :packageName AND bucketStart >= :startMs AND bucketStart < :endMs")
    suspend fun getTotalBytesForPackage(packageName: String, startMs: Long, endMs: Long): Long

    @Query("SELECT * FROM usage_snapshots WHERE bucketStart >= :startMs AND bucketStart < :endMs AND packageName = :packageName ORDER BY bucketStart")
    fun observePackageBetween(packageName: String, startMs: Long, endMs: Long): Flow<List<UsageSnapshotEntity>>

    @Query("DELETE FROM usage_snapshots WHERE packageName = :packageName")
    suspend fun deleteByPackageName(packageName: String)

    @Query("DELETE FROM usage_snapshots WHERE networkType = :networkType AND networkIdentifier = :networkIdentifier AND bucketStart = :bucketStart")
    suspend fun deleteBucket(networkType: String, networkIdentifier: String, bucketStart: Long): Int

    @Query("DELETE FROM usage_snapshots WHERE networkType = :networkType AND bucketStart = :bucketStart")
    suspend fun deleteBucketByType(networkType: String, bucketStart: Long): Int

    @Query(
        "DELETE FROM usage_snapshots WHERE id NOT IN (" +
            "SELECT MAX(id) FROM usage_snapshots " +
            "GROUP BY uid, packageName, networkType, networkIdentifier, bucketStart" +
            ")",
    )
    suspend fun deleteHistoricalIdentifierDuplicates(): Int

    @Query("DELETE FROM usage_snapshots WHERE bucketStart < :cutoffMs")
    suspend fun deleteOlderThan(cutoffMs: Long)

    @Query("DELETE FROM usage_snapshots")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM usage_snapshots")
    suspend fun countAll(): Int
}
