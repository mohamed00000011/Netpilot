package com.netpilot.app.data.local.db.entities

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "package_alert_logs",
    foreignKeys = [
        ForeignKey(
            entity = DataPackageEntity::class,
            parentColumns = ["id"],
            childColumns = ["packageId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["packageId", "cycleKey", "thresholdPercent"], unique = true),
        Index(value = ["packageId"]),
    ],
)
data class PackageAlertLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val packageId: Long,
    val cycleKey: String,
    val thresholdPercent: Int,
    val triggeredAt: Long,
)
