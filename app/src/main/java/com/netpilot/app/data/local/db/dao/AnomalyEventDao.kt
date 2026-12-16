package com.netpilot.app.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.netpilot.app.data.local.db.entities.AnomalyEventEntity

@Dao
interface AnomalyEventDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(event: AnomalyEventEntity): Long

    @Query("SELECT * FROM anomaly_events ORDER BY detectedAt DESC")
    suspend fun getAll(): List<AnomalyEventEntity>

    @Query("SELECT DISTINCT packageName FROM anomaly_events WHERE detectedAt >= :sinceMs")
    suspend fun getPackageNamesSince(sinceMs: Long): List<String>

    @Query("DELETE FROM anomaly_events WHERE detectedAt < :cutoffMs")
    suspend fun deleteOlderThan(cutoffMs: Long)

    @Query("DELETE FROM anomaly_events")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM anomaly_events")
    suspend fun countAll(): Int
}
