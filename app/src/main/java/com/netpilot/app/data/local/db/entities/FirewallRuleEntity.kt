package com.netpilot.app.data.local.db.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "firewall_rules")
data class FirewallRuleEntity(
    @PrimaryKey val packageName: String,
    val uid: Int,
    val allowWifi: Boolean = true,
    val allowMobile: Boolean = true,
    val blockBackground: Boolean = false,
    val whitelistAllowed: Boolean = false,
    val isSystemApp: Boolean = false,
    val updatedAt: Long = 0L,
)
