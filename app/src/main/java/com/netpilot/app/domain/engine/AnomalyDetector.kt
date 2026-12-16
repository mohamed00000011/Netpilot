package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.AnomalyEvent

/**
 * Pure anomaly detector (docs/02-requirements.md MON-11, docs/07-database-privacy.md §5).
 *
 * Rules:
 * - At least 24 hours of history since firstSeenAt.
 * - Last-hour usage must be greater than 3x the hourly baseline and greater than 10 MB.
 * - 6-hour cooldown per app using lastAnomalyAlertAt.
 */
object AnomalyDetector {

    const val MIN_BASELINE_HISTORY_MS = 24L * 60 * 60 * 1000
    const val COOLDOWN_MS = 6L * 60 * 60 * 1000
    const val MULTIPLIER = 3.0
    const val MIN_WINDOW_BYTES = 10L * 1024 * 1024

    fun detect(
        packageName: String,
        windowBytes: Long,
        baselineHourlyAvgBytes: Double,
        firstSeenAt: Long,
        lastAnomalyAlertAt: Long?,
        nowMs: Long,
    ): AnomalyEvent? {
        if (packageName.isBlank()) return null
        if (firstSeenAt <= 0L || nowMs - firstSeenAt < MIN_BASELINE_HISTORY_MS) return null
        if (lastAnomalyAlertAt != null && lastAnomalyAlertAt <= nowMs && nowMs - lastAnomalyAlertAt < COOLDOWN_MS) return null
        if (windowBytes <= MIN_WINDOW_BYTES) return null
        if (baselineHourlyAvgBytes.isNaN() || baselineHourlyAvgBytes < 0.0 || baselineHourlyAvgBytes.isInfinite()) return null
        if (windowBytes <= MULTIPLIER * baselineHourlyAvgBytes) return null

        return AnomalyEvent(
            packageName = packageName,
            detectedAt = nowMs,
            windowBytes = windowBytes,
            baselineHourlyAvgBytes = baselineHourlyAvgBytes,
            ratio = if (baselineHourlyAvgBytes > 0.0) {
                windowBytes.toDouble() / baselineHourlyAvgBytes
            } else {
                null
            },
        )
    }
}
