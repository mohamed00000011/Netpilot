package com.netpilot.app.data.local.db.entities

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "anomaly_events",
    indices = [
        Index(value = ["packageName", "detectedAt"]),
        Index(value = ["detectedAt"]),
    ],
)
data class AnomalyEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val packageName: String,
    val detectedAt: Long,
    val windowBytes: Long,
    val baselineHourlyAvgBytes: Double,
    val ratio: Double? = null,
)
