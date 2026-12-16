package com.netpilot.app.domain.model

import java.time.LocalDate

data class PackageForecast(
    val packageId: Long,
    val usedBytes: Long,
    val remainingBytes: Long,
    val usedPercent: Double,
    val dailyAvgBytesPerDay: Double,
    val estimatedDaysLeft: Int?,
    val willLastUntilRenewal: Boolean,
    val cycleStartDate: LocalDate,
    val cycleEndDate: LocalDate,
    val cycleKey: String,
)
