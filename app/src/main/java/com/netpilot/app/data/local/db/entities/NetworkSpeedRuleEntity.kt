package com.netpilot.app.data.local.db.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "network_speed_rules")
data class NetworkSpeedRuleEntity(
    @PrimaryKey
    val networkKey: String,
    val displayName: String,
    val networkType: String,
    val speedLimitEnabled: Boolean,
    val downloadLimitKbps: Int,
    val uploadLimitKbps: Int,
    val configuredByUser: Boolean,
    val updatedAt: Long,
)
