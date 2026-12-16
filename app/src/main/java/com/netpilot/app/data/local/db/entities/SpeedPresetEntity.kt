package com.netpilot.app.data.local.db.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "speed_presets")
data class SpeedPresetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val label: String,
    val downloadKbps: Int,
    val uploadKbps: Int,
    val isDefault: Boolean = true,
)
