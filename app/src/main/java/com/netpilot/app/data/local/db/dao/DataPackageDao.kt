package com.netpilot.app.data.local.db.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.netpilot.app.data.local.db.entities.DataPackageEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface DataPackageDao {

    @Query("SELECT * FROM data_packages ORDER BY id")
    fun observeAll(): Flow<List<DataPackageEntity>>

    @Query("SELECT * FROM data_packages ORDER BY id")
    suspend fun getAll(): List<DataPackageEntity>

    @Query("SELECT * FROM data_packages WHERE isActive = 1 ORDER BY id")
    suspend fun getActive(): List<DataPackageEntity>

    /**
     * Uses UPDATE/INSERT instead of INSERT OR REPLACE so editing a package never deletes
     * its row (which would cascade-delete package_alert_logs and re-fire alerts).
     */
    @Upsert
    suspend fun upsert(pkg: DataPackageEntity): Long

    @Query("DELETE FROM data_packages WHERE id = :id")
    suspend fun deleteById(id: Long)

    /** Returns the number of updated rows (0 when the package was deleted concurrently). */
    @Query("UPDATE data_packages SET trackedDeltaBytes = :deltaBytes, trackedCycleKey = :cycleKey WHERE id = :id")
    suspend fun updateTrackedDelta(id: Long, deltaBytes: Long, cycleKey: String): Int

    @Query("UPDATE data_packages SET trackedDeltaBytes = 0, trackedCycleKey = ''")
    suspend fun resetAllTrackedDeltas()
}
