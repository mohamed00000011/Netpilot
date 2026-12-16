package com.netpilot.app.domain.model

data class DataPackage(
    val id: Long = 0L,
    val name: String,
    val networkType: NetworkType,
    val networkIdentifier: String? = null,
    val limitBytes: Long,
    val initialUsedBytes: Long = 0L,
    val cycleStartDay: Int,
    val alertThresholds: List<Int> = DEFAULT_ALERT_THRESHOLDS,
    val cycleResetAt: Long? = null,
    val trackedDeltaBytes: Long = 0L,
    val trackedCycleKey: String = "",
    val isActive: Boolean = true,
    val createdAt: Long = 0L,
) {
    companion object {
        val DEFAULT_ALERT_THRESHOLDS = listOf(50, 80, 90, 100)
        const val DEFAULT_ALERT_THRESHOLDS_STRING = "50,80,90,100"
    }
}
