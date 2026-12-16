package com.netpilot.app.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.netpilot.app.data.local.db.entities.TrafficSyncCursorEntity

@Dao
interface TrafficSyncCursorDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(cursor: TrafficSyncCursorEntity)

    @Query("SELECT * FROM traffic_sync_cursors WHERE cursorKey = :cursorKey")
    suspend fun get(cursorKey: String): TrafficSyncCursorEntity?

    @Query("SELECT * FROM traffic_sync_cursors")
    suspend fun getAll(): List<TrafficSyncCursorEntity>

    @Query("DELETE FROM traffic_sync_cursors")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM traffic_sync_cursors")
    suspend fun countAll(): Int
}
