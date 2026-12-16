package com.netpilot.app.domain.model

data class FirewallRule(
    val packageName: String,
    val uid: Int,
    val allowWifi: Boolean = true,
    val allowMobile: Boolean = true,
    val blockBackground: Boolean = false,
    val whitelistAllowed: Boolean = false,
    val isSystemApp: Boolean = false,
    val updatedAt: Long = 0L,
)
