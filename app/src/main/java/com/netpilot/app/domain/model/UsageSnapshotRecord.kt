package com.netpilot.app.domain.model

import com.netpilot.app.domain.engine.ByteTotals

data class UsageSnapshotRecord(
    val bucketStart: Long,
    val packageName: String,
    val uid: Int,
    val networkType: NetworkType,
    val networkIdentifier: String = "",
    val rxForegroundBytes: Long = 0L,
    val txForegroundBytes: Long = 0L,
    val rxBackgroundBytes: Long = 0L,
    val txBackgroundBytes: Long = 0L,
) {
    val totalBytes: Long
        get() = ByteTotals.sumSaturated(
            listOf(rxForegroundBytes, txForegroundBytes, rxBackgroundBytes, txBackgroundBytes),
        )
}
