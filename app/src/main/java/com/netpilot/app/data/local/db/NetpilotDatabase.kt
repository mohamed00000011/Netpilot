package com.netpilot.app.data.local.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.netpilot.app.data.local.db.dao.AnomalyEventDao
import com.netpilot.app.data.local.db.dao.AppLastSeenDao
import com.netpilot.app.data.local.db.dao.DataPackageDao
import com.netpilot.app.data.local.db.dao.FirewallRuleDao
import com.netpilot.app.data.local.db.dao.PackageAlertLogDao
import com.netpilot.app.data.local.db.dao.SpeedPresetDao
import com.netpilot.app.data.local.db.dao.TrafficSyncCursorDao
import com.netpilot.app.data.local.db.dao.UsageSnapshotDao
import com.netpilot.app.data.local.db.entities.AnomalyEventEntity
import com.netpilot.app.data.local.db.entities.AppLastSeenEntity
import com.netpilot.app.data.local.db.entities.DataPackageEntity
import com.netpilot.app.data.local.db.entities.FirewallRuleEntity
import com.netpilot.app.data.local.db.entities.PackageAlertLogEntity
import com.netpilot.app.data.local.db.entities.SpeedPresetEntity
import com.netpilot.app.data.local.db.entities.TrafficSyncCursorEntity
import com.netpilot.app.data.local.db.entities.UsageSnapshotEntity

@Database(
    entities = [
        UsageSnapshotEntity::class,
        AppLastSeenEntity::class,
        FirewallRuleEntity::class,
        DataPackageEntity::class,
        SpeedPresetEntity::class,
        AnomalyEventEntity::class,
        PackageAlertLogEntity::class,
        TrafficSyncCursorEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class NetpilotDatabase : RoomDatabase() {

    abstract fun usageSnapshotDao(): UsageSnapshotDao
    abstract fun appLastSeenDao(): AppLastSeenDao
    abstract fun firewallRuleDao(): FirewallRuleDao
    abstract fun dataPackageDao(): DataPackageDao
    abstract fun speedPresetDao(): SpeedPresetDao
    abstract fun anomalyEventDao(): AnomalyEventDao
    abstract fun packageAlertLogDao(): PackageAlertLogDao
    abstract fun trafficSyncCursorDao(): TrafficSyncCursorDao

    companion object {
        const val DATABASE_NAME = "netpilot.db"

        fun create(context: Context): NetpilotDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                NetpilotDatabase::class.java,
                DATABASE_NAME,
            )
                .addCallback(SeedCallback)
                .build()
    }
}

/**
 * Seeds default rows synchronously inside onCreate to avoid an empty-read race
 * (docs/07-database-privacy.md §1).
 */
internal object SeedCallback : RoomDatabase.Callback() {

    private val speedPresets = listOf(
        Triple("256 Kbps", 256, 256),
        Triple("512 Kbps", 512, 512),
        Triple("1 Mbps", 1000, 1000),
        Triple("5 Mbps", 5000, 5000),
        Triple("10 Mbps", 10000, 10000),
        Triple("15 Mbps", 15000, 15000),
        Triple("بدون حدود", 0, 0),
    )

    private val defaultFirewallExceptions = listOf(
        "com.android.systemui",
        "com.google.android.gms",
        "com.android.vending",
        "com.android.providers.downloads",
    )

    override fun onCreate(db: SupportSQLiteDatabase) {
        super.onCreate(db)
        seedSpeedPresets(db)
        seedFirewallExceptions(db)
    }

    private fun seedSpeedPresets(db: SupportSQLiteDatabase) {
        speedPresets.forEach { (label, downloadKbps, uploadKbps) ->
            val safeLabel = label.replace("'", "''")
            db.execSQL(
                "INSERT INTO speed_presets (label, downloadKbps, uploadKbps, isDefault) " +
                    "VALUES ('$safeLabel', $downloadKbps, $uploadKbps, 1)",
            )
        }
    }

    private fun seedFirewallExceptions(db: SupportSQLiteDatabase) {
        defaultFirewallExceptions.forEach { packageName ->
            db.execSQL(
                "INSERT OR IGNORE INTO firewall_rules " +
                    "(packageName, uid, allowWifi, allowMobile, blockBackground, whitelistAllowed, isSystemApp, updatedAt) " +
                    "VALUES ('$packageName', 0, 1, 1, 0, 1, 1, 0)",
            )
        }
    }
}
