package com.netpilot.app.data.local.db.dao

import androidx.room.Dao
import androidx.room.Query
import com.netpilot.app.data.local.db.entities.SpeedPresetEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SpeedPresetDao {

    @Query("SELECT * FROM speed_presets ORDER BY id")
    fun observeAll(): Flow<List<SpeedPresetEntity>>

    @Query("SELECT * FROM speed_presets ORDER BY id")
    suspend fun getAll(): List<SpeedPresetEntity>
}
