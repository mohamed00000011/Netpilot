package com.netpilot.app.domain.model

data class AnomalyEvent(
    val packageName: String,
    val detectedAt: Long,
    val windowBytes: Long,
    val baselineHourlyAvgBytes: Double,
    val ratio: Double?,
)
