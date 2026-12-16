package com.netpilot.app.data.system

import android.net.TrafficStats

/**
 * Samples real device-wide live speed (Rx/Tx bytes per second) using TrafficStats.
 * The first call returns zero because it has no previous reference point.
 */
class TrafficStatsSampler(
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    data class SpeedSample(
        val rxBytesPerSec: Long,
        val txBytesPerSec: Long,
    )

    private var lastRx: Long = -1L
    private var lastTx: Long = -1L
    private var lastSampleAtMs: Long = 0L

    @Synchronized
    fun sample(): SpeedSample {
        val rx = TrafficStats.getTotalRxBytes()
        val tx = TrafficStats.getTotalTxBytes()
        val now = nowMs()
        if (rx < 0L || tx < 0L) return SpeedSample(0L, 0L)

        val previousRx = lastRx
        val previousTx = lastTx
        val previousAt = lastSampleAtMs
        lastRx = rx
        lastTx = tx
        lastSampleAtMs = now

        if (previousRx < 0L || previousTx < 0L) return SpeedSample(0L, 0L)
        val elapsedMs = now - previousAt
        if (elapsedMs <= 0L) return SpeedSample(0L, 0L)

        val deltaRx = (rx - previousRx).coerceAtLeast(0L)
        val deltaTx = (tx - previousTx).coerceAtLeast(0L)
        val seconds = elapsedMs / 1000.0
        return SpeedSample(
            rxBytesPerSec = (deltaRx / seconds).toLong(),
            txBytesPerSec = (deltaTx / seconds).toLong(),
        )
    }

    @Synchronized
    fun reset() {
        lastRx = -1L
        lastTx = -1L
        lastSampleAtMs = 0L
    }
}
