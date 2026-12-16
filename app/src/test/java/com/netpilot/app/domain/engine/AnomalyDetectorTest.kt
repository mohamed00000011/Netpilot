package com.netpilot.app.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AnomalyDetectorTest {

    private val hourMs = 60L * 60 * 1000
    private val mb = 1024L * 1024L
    private val now = 1_800_000_000_000L

    @Test
    fun noAlertBefore24HoursOfHistory() {
        val event = AnomalyDetector.detect(
            packageName = "com.example.app",
            windowBytes = 100 * mb,
            baselineHourlyAvgBytes = 1 * mb.toDouble(),
            firstSeenAt = now - 23 * hourMs,
            lastAnomalyAlertAt = null,
            nowMs = now,
        )
        assertNull(event)
    }

    @Test
    fun alertsWhenUsageIsAbove3xAndAbove10Mb() {
        val event = AnomalyDetector.detect(
            packageName = "com.example.app",
            windowBytes = 40 * mb,
            baselineHourlyAvgBytes = 10 * mb.toDouble(),
            firstSeenAt = now - 48 * hourMs,
            lastAnomalyAlertAt = null,
            nowMs = now,
        )
        assertNotNull(event)
        assertEquals("com.example.app", event!!.packageName)
        assertEquals(now, event.detectedAt)
        assertEquals(40 * mb, event.windowBytes)
        assertEquals(4.0, event.ratio!!, 1e-9)
    }

    @Test
    fun noAlertWhenBelow10MbEvenIfAbove3x() {
        val event = AnomalyDetector.detect(
            packageName = "com.example.app",
            windowBytes = 10 * mb, // equal to threshold, not greater
            baselineHourlyAvgBytes = 1 * mb.toDouble(),
            firstSeenAt = now - 48 * hourMs,
            lastAnomalyAlertAt = null,
            nowMs = now,
        )
        assertNull(event)
    }

    @Test
    fun noAlertWhenNotAbove3xBaseline() {
        val event = AnomalyDetector.detect(
            packageName = "com.example.app",
            windowBytes = 30 * mb, // exactly 3x -> not greater
            baselineHourlyAvgBytes = 10 * mb.toDouble(),
            firstSeenAt = now - 48 * hourMs,
            lastAnomalyAlertAt = null,
            nowMs = now,
        )
        assertNull(event)
    }

    @Test
    fun zeroBaselineWithEnoughHistoryAndHighUsageAlerts() {
        val event = AnomalyDetector.detect(
            packageName = "com.example.app",
            windowBytes = 15 * mb,
            baselineHourlyAvgBytes = 0.0,
            firstSeenAt = now - 24 * hourMs,
            lastAnomalyAlertAt = null,
            nowMs = now,
        )
        assertNotNull(event)
        assertNull(event!!.ratio)
    }

    @Test
    fun cooldownBlocksAlertsFor6Hours() {
        val blocked = AnomalyDetector.detect(
            packageName = "com.example.app",
            windowBytes = 40 * mb,
            baselineHourlyAvgBytes = 10 * mb.toDouble(),
            firstSeenAt = now - 48 * hourMs,
            lastAnomalyAlertAt = now - 5 * hourMs,
            nowMs = now,
        )
        assertNull(blocked)

        val allowed = AnomalyDetector.detect(
            packageName = "com.example.app",
            windowBytes = 40 * mb,
            baselineHourlyAvgBytes = 10 * mb.toDouble(),
            firstSeenAt = now - 48 * hourMs,
            lastAnomalyAlertAt = now - 6 * hourMs,
            nowMs = now,
        )
        assertNotNull(allowed)
    }

    @Test
    fun nanOrNegativeBaselineReturnsNull() {
        assertNull(
            AnomalyDetector.detect(
                packageName = "com.example.app",
                windowBytes = 50 * mb,
                baselineHourlyAvgBytes = Double.NaN,
                firstSeenAt = now - 48 * hourMs,
                lastAnomalyAlertAt = null,
                nowMs = now,
            ),
        )
        assertNull(
            AnomalyDetector.detect(
                packageName = "com.example.app",
                windowBytes = 50 * mb,
                baselineHourlyAvgBytes = -10.0,
                firstSeenAt = now - 48 * hourMs,
                lastAnomalyAlertAt = null,
                nowMs = now,
            ),
        )
    }

    @Test
    fun blankPackageInfiniteBaselineAndClockRollbackHandledSafely() {
        assertNull(
            AnomalyDetector.detect(
                packageName = "   ",
                windowBytes = 50 * mb,
                baselineHourlyAvgBytes = 1.0,
                firstSeenAt = now - 48 * hourMs,
                lastAnomalyAlertAt = null,
                nowMs = now,
            ),
        )
        assertNull(
            AnomalyDetector.detect(
                packageName = "com.example.app",
                windowBytes = 50 * mb,
                baselineHourlyAvgBytes = Double.POSITIVE_INFINITY,
                firstSeenAt = now - 48 * hourMs,
                lastAnomalyAlertAt = null,
                nowMs = now,
            ),
        )
        // If wall clock rolled back so lastAnomalyAlertAt > nowMs, cooldown does not freeze alerts.
        assertNotNull(
            AnomalyDetector.detect(
                packageName = "com.example.app",
                windowBytes = 50 * mb,
                baselineHourlyAvgBytes = 1 * mb.toDouble(),
                firstSeenAt = now - 48 * hourMs,
                lastAnomalyAlertAt = now + 24 * hourMs,
                nowMs = now,
            ),
        )
    }
}
