package com.netpilot.app.domain.model

data class NetworkSpeedRule(
    val networkKey: String,
    val displayName: String,
    val networkType: NetworkType,
    val speedLimitEnabled: Boolean,
    val downloadLimitKbps: Int,
    val uploadLimitKbps: Int,
    val configuredByUser: Boolean,
    val updatedAt: Long,
)
