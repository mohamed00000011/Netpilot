package com.netpilot.app.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.netpilot.app.data.local.db.entities.NetworkSpeedRuleEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface NetworkSpeedRuleDao {

    @Query("SELECT * FROM network_speed_rules ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<NetworkSpeedRuleEntity>>

    @Query("SELECT * FROM network_speed_rules ORDER BY updatedAt DESC")
    suspend fun getAll(): List<NetworkSpeedRuleEntity>

    @Query("SELECT * FROM network_speed_rules WHERE networkKey = :networkKey LIMIT 1")
    suspend fun getByKey(networkKey: String): NetworkSpeedRuleEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: NetworkSpeedRuleEntity)

    @Query("DELETE FROM network_speed_rules WHERE networkKey = :networkKey")
    suspend fun deleteByKey(networkKey: String)
}
