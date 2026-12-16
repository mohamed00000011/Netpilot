package com.netpilot.app.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveSpeedCalculatorTest {

    @Test
    fun engineCountersAreUsedOnlyWhenVpnIsRunningAndShapingIsOn() {
        assertTrue(LiveSpeedCalculator.useEngineCounters(vpnRunning = true, speedCounting = true))
        assertFalse(LiveSpeedCalculator.useEngineCounters(vpnRunning = false, speedCounting = true))
        assertFalse(LiveSpeedCalculator.useEngineCounters(vpnRunning = true, speedCounting = false))
        assertFalse(LiveSpeedCalculator.useEngineCounters(vpnRunning = false, speedCounting = false))
    }

    @Test
    fun computesBytesPerSecondFromCounterDelta() {
        val sample = LiveSpeedCalculator.between(
            previousRx = 1000L,
            previousTx = 500L,
            previousAtMs = 10_000L,
            rx = 3000L,
            tx = 1500L,
            nowMs = 12_000L,
        )
        assertEquals(1000L, sample.rxBytesPerSec) // 2000 bytes / 2 s
        assertEquals(500L, sample.txBytesPerSec) // 1000 bytes / 2 s
    }

    @Test
    fun firstSampleReturnsZero() {
        val sample = LiveSpeedCalculator.between(
            previousRx = -1L,
            previousTx = -1L,
            previousAtMs = 0L,
            rx = 5000L,
            tx = 4000L,
            nowMs = 1_000L,
        )
        assertEquals(0L, sample.rxBytesPerSec)
        assertEquals(0L, sample.txBytesPerSec)
    }

    @Test
    fun counterResetOrInvalidReadingNeverProducesANegativeSpeed() {
        val reset = LiveSpeedCalculator.between(
            previousRx = 9000L,
            previousTx = 8000L,
            previousAtMs = 1_000L,
            rx = 100L,
            tx = 50L,
            nowMs = 2_000L,
        )
        assertEquals(0L, reset.rxBytesPerSec)
        assertEquals(0L, reset.txBytesPerSec)

        val invalid = LiveSpeedCalculator.between(
            previousRx = 100L,
            previousTx = 100L,
            previousAtMs = 1_000L,
            rx = -1L,
            tx = 200L,
            nowMs = 2_000L,
        )
        assertEquals(0L, invalid.rxBytesPerSec)
        assertEquals(0L, invalid.txBytesPerSec)
    }

    @Test
    fun nonPositiveElapsedTimeReturnsZero() {
        val same = LiveSpeedCalculator.between(
            previousRx = 100L,
            previousTx = 100L,
            previousAtMs = 5_000L,
            rx = 500L,
            tx = 600L,
            nowMs = 5_000L,
        )
        assertEquals(0L, same.rxBytesPerSec)
        val backwards = LiveSpeedCalculator.between(
            previousRx = 100L,
            previousTx = 100L,
            previousAtMs = 5_000L,
            rx = 500L,
            tx = 600L,
            nowMs = 4_000L,
        )
        assertEquals(0L, backwards.txBytesPerSec)
    }
}
