package com.netpilot.app.data.local.db.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "app_last_seen")
data class AppLastSeenEntity(
    @PrimaryKey val packageName: String,
    val lastConnectedAt: Long,
    val source: String,
    val firstSeenAt: Long,
    val lastAnomalyAlertAt: Long? = null,
)
