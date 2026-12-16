package com.netpilot.app.domain.engine

/**
 * Pure scheduler policy for the forwarder selector loop (docs/05-vpn-engine.md §6.5).
 *
 * The loop wakes fast (200 ms) only while something needs attention (active handshake,
 * unacknowledged segments, non-empty queues or an active rate-limit wake). When everything
 * is idle it sleeps for a full second so the processor is not woken 5 times a second.
 */
object TunLoopPolicy {

    const val ACTIVE_TIMEOUT_MS = 200L
    const val IDLE_TIMEOUT_MS = 1_000L

    fun selectTimeoutMs(
        shaperDelayMs: Long,
        hasUrgentTimers: Boolean,
        activeTimeoutMs: Long = ACTIVE_TIMEOUT_MS,
        idleTimeoutMs: Long = IDLE_TIMEOUT_MS,
    ): Long {
        val safeActive = activeTimeoutMs.coerceAtLeast(1L)
        val safeIdle = idleTimeoutMs.coerceAtLeast(1L)
        return when {
            shaperDelayMs > 0L -> minOf(safeActive, shaperDelayMs.coerceAtLeast(1L))
            hasUrgentTimers -> safeActive
            else -> safeIdle
        }
    }
}
