package com.netpilot.app.data.local.db.entities

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "usage_snapshots",
    indices = [
        Index(
            value = ["uid", "packageName", "networkType", "networkIdentifier", "bucketStart"],
            unique = true,
        ),
        Index(value = ["bucketStart", "networkType"]),
        Index(value = ["packageName", "bucketStart"]),
    ],
)
data class UsageSnapshotEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val bucketStart: Long,
    val packageName: String,
    val uid: Int,
    val networkType: String,
    @ColumnInfo(defaultValue = "''") val networkIdentifier: String = "",
    val rxForegroundBytes: Long = 0L,
    val txForegroundBytes: Long = 0L,
    val rxBackgroundBytes: Long = 0L,
    val txBackgroundBytes: Long = 0L,
)
