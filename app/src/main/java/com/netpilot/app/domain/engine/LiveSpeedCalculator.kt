package com.netpilot.app.domain.engine

/**
 * Pure live-speed decisions and rate math (docs/03-android-feasibility.md §هـ).
 *
 * While the VPN is running with speed shaping enabled, every app packet passes `tun0`, so
 * `TrafficStats.getTotalRxBytes()` counts both the physical interface and `tun0` (double
 * counting). In that mode the sampler reads the engine byte counters instead.
 */
object LiveSpeedCalculator {

    data class Sample(
        val rxBytesPerSec: Long,
        val txBytesPerSec: Long,
    )

    /** True when the live speed must come from the VPN engine counters, not TrafficStats. */
    fun useEngineCounters(vpnRunning: Boolean, speedCounting: Boolean): Boolean =
        vpnRunning && speedCounting

    /**
     * Bytes-per-second between two cumulative counter readings. A negative or zero elapsed
     * time, an invalid reading, or a counter reset (new value below the old one) yields 0.
     */
    fun between(
        previousRx: Long,
        previousTx: Long,
        previousAtMs: Long,
        rx: Long,
        tx: Long,
        nowMs: Long,
    ): Sample {
        if (previousRx < 0L || previousTx < 0L || rx < 0L || tx < 0L) return Sample(0L, 0L)
        val elapsedMs = nowMs - previousAtMs
        if (elapsedMs <= 0L) return Sample(0L, 0L)
        val deltaRx = (rx - previousRx).coerceAtLeast(0L)
        val deltaTx = (tx - previousTx).coerceAtLeast(0L)
        val seconds = elapsedMs / 1000.0
        return Sample(
            rxBytesPerSec = (deltaRx / seconds).toLong(),
            txBytesPerSec = (deltaTx / seconds).toLong(),
        )
    }
}
