package com.netpilot.app.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class TunLoopPolicyTest {

    @Test
    fun idleLoopSleepsForAFullSecond() {
        assertEquals(
            TunLoopPolicy.IDLE_TIMEOUT_MS,
            TunLoopPolicy.selectTimeoutMs(shaperDelayMs = 0L, hasUrgentTimers = false),
        )
        assertEquals(1_000L, TunLoopPolicy.IDLE_TIMEOUT_MS)
    }

    @Test
    fun urgentTimersUseTheActiveTimeout() {
        assertEquals(
            TunLoopPolicy.ACTIVE_TIMEOUT_MS,
            TunLoopPolicy.selectTimeoutMs(shaperDelayMs = 0L, hasUrgentTimers = true),
        )
        assertEquals(200L, TunLoopPolicy.ACTIVE_TIMEOUT_MS)
    }

    @Test
    fun shaperWakeNeverWaitsLongerThanItsDelay() {
        // A shaper wake 30 ms away is honoured exactly.
        assertEquals(30L, TunLoopPolicy.selectTimeoutMs(shaperDelayMs = 30L, hasUrgentTimers = false))
        // A far shaper wake is capped by the active timeout even when idle.
        assertEquals(200L, TunLoopPolicy.selectTimeoutMs(shaperDelayMs = 5_000L, hasUrgentTimers = false))
        // A 1 ms shaper wake is honoured exactly so select never blocks past it.
        assertEquals(1L, TunLoopPolicy.selectTimeoutMs(shaperDelayMs = 1L, hasUrgentTimers = false))
        // No shaper wake and urgent timers use the active timeout.
        assertEquals(200L, TunLoopPolicy.selectTimeoutMs(shaperDelayMs = 0L, hasUrgentTimers = true))
    }

    @Test
    fun shaperWakeWinsOverUrgentTimers() {
        assertEquals(
            50L,
            TunLoopPolicy.selectTimeoutMs(shaperDelayMs = 50L, hasUrgentTimers = true),
        )
    }

    @Test
    fun nonPositiveCustomTimeoutsAreClampedToAtLeastOneMs() {
        assertEquals(1L, TunLoopPolicy.selectTimeoutMs(shaperDelayMs = 0L, hasUrgentTimers = true, activeTimeoutMs = 0L))
        assertEquals(1L, TunLoopPolicy.selectTimeoutMs(shaperDelayMs = 0L, hasUrgentTimers = false, idleTimeoutMs = -5L))
    }
}
