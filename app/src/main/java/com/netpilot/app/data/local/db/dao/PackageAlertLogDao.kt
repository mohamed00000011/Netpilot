package com.netpilot.app.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.netpilot.app.data.local.db.entities.PackageAlertLogEntity

@Dao
interface PackageAlertLogDao {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(log: PackageAlertLogEntity): Long

    @Query("SELECT thresholdPercent FROM package_alert_logs WHERE packageId = :packageId AND cycleKey = :cycleKey")
    suspend fun getAlertedThresholds(packageId: Long, cycleKey: String): List<Int>

    @Query("DELETE FROM package_alert_logs WHERE triggeredAt < :cutoffMs")
    suspend fun deleteOlderThan(cutoffMs: Long)

    @Query("DELETE FROM package_alert_logs")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM package_alert_logs")
    suspend fun countAll(): Int
}
