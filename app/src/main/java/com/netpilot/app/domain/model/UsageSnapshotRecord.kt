package com.netpilot.app.domain.model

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
        get() = rxForegroundBytes + txForegroundBytes + rxBackgroundBytes + txBackgroundBytes
}
