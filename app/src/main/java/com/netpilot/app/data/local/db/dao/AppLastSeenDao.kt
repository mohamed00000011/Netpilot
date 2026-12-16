package com.netpilot.app.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.netpilot.app.data.local.db.entities.AppLastSeenEntity

@Dao
interface AppLastSeenDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: AppLastSeenEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entries: List<AppLastSeenEntity>)

    @Query("SELECT * FROM app_last_seen WHERE packageName = :packageName")
    suspend fun get(packageName: String): AppLastSeenEntity?

    @Query("SELECT * FROM app_last_seen")
    suspend fun getAll(): List<AppLastSeenEntity>

    @Query("SELECT lastAnomalyAlertAt FROM app_last_seen WHERE packageName = :packageName")
    suspend fun getLastAnomalyAlertAt(packageName: String): Long?

    @Query("UPDATE app_last_seen SET lastAnomalyAlertAt = :timestampMs WHERE packageName = :packageName")
    suspend fun setLastAnomalyAlertAt(packageName: String, timestampMs: Long?)

    @Query("DELETE FROM app_last_seen WHERE lastConnectedAt < :cutoffMs")
    suspend fun deleteOlderThan(cutoffMs: Long)

    @Query("DELETE FROM app_last_seen")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM app_last_seen")
    suspend fun countAll(): Int
}
