package com.netpilot.app.domain.model

import com.netpilot.app.domain.engine.ByteTotals

data class AppUsageSummary(
    val packageName: String,
    val uid: Int,
    val rxBytes: Long = 0L,
    val txBytes: Long = 0L,
    val foregroundBytes: Long = 0L,
    val backgroundBytes: Long = 0L,
    val lastConnectedAt: Long? = null,
    val isSystemApp: Boolean = false,
) {
    val totalBytes: Long
        get() = ByteTotals.addSaturated(rxBytes, txBytes)
}
