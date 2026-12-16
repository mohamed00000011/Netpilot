package com.netpilot.app.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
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

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(pkg: DataPackageEntity): Long

    @Query("DELETE FROM data_packages WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("UPDATE data_packages SET trackedDeltaBytes = :deltaBytes, trackedCycleKey = :cycleKey WHERE id = :id")
    suspend fun updateTrackedDelta(id: Long, deltaBytes: Long, cycleKey: String)

    @Query("UPDATE data_packages SET trackedDeltaBytes = 0, trackedCycleKey = ''")
    suspend fun resetAllTrackedDeltas()
}
