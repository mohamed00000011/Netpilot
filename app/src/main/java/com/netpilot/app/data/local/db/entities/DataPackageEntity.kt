package com.netpilot.app.data.local.db.entities

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "data_packages")
data class DataPackageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val networkType: String,
    val networkIdentifier: String? = null,
    val limitBytes: Long,
    val initialUsedBytes: Long = 0L,
    val cycleStartDay: Int,
    @ColumnInfo(defaultValue = "'50,80,90,100'")
    val alertThresholds: String = "50,80,90,100",
    val cycleResetAt: Long? = null,
    @ColumnInfo(defaultValue = "0")
    val trackedDeltaBytes: Long = 0L,
    @ColumnInfo(defaultValue = "''")
    val trackedCycleKey: String = "",
    @ColumnInfo(defaultValue = "1")
    val isActive: Boolean = true,
    val createdAt: Long = 0L,
)
