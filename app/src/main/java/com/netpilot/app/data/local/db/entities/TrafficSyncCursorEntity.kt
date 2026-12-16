package com.netpilot.app.data.local.db.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "traffic_sync_cursors")
data class TrafficSyncCursorEntity(
    @PrimaryKey val cursorKey: String,
    val lastCumulativeRx: Long,
    val lastCumulativeTx: Long,
    val lastElapsedRealtimeMs: Long,
    val updatedAt: Long,
)
