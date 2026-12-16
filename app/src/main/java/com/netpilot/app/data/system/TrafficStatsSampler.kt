package com.netpilot.app.data.system

import android.net.TrafficStats
import com.netpilot.app.domain.engine.LiveSpeedCalculator
import com.netpilot.app.service.vpn.EngineTrafficCounters
import com.netpilot.app.service.vpn.VpnStateHolder

/**
 * Samples real device-wide live speed (Rx/Tx bytes per second).
 *
 * While the VPN runs with speed shaping enabled, all app traffic passes `tun0`, and
 * `TrafficStats` would count both `tun0` and the physical interface. In that mode the
 * counts come from [EngineTrafficCounters]. Otherwise `TrafficStats` is used.
 * The first call after a source change returns zero because it has no reference point.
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
    private var usingEngineCounters: Boolean = false

    @Synchronized
    fun sample(): SpeedSample {
        val engineMode = LiveSpeedCalculator.useEngineCounters(
            vpnRunning = VpnStateHolder.state.value.running,
            speedCounting = EngineTrafficCounters.counting,
        )
        if (engineMode != usingEngineCounters) {
            // Switching source: old counter values are not comparable with new ones.
            usingEngineCounters = engineMode
            lastRx = -1L
            lastTx = -1L
            lastSampleAtMs = 0L
        }

        val rx: Long
        val tx: Long
        if (engineMode) {
            val snapshot = EngineTrafficCounters.snapshot()
            rx = snapshot.first
            tx = snapshot.second
        } else {
            rx = TrafficStats.getTotalRxBytes()
            tx = TrafficStats.getTotalTxBytes()
        }
        if (rx < 0L || tx < 0L) return SpeedSample(0L, 0L)

        val now = nowMs()
        val result = LiveSpeedCalculator.between(
            previousRx = lastRx,
            previousTx = lastTx,
            previousAtMs = lastSampleAtMs,
            rx = rx,
            tx = tx,
            nowMs = now,
        )
        lastRx = rx
        lastTx = tx
        lastSampleAtMs = now
        return SpeedSample(
            rxBytesPerSec = result.rxBytesPerSec,
            txBytesPerSec = result.txBytesPerSec,
        )
    }

    @Synchronized
    fun reset() {
        lastRx = -1L
        lastTx = -1L
        lastSampleAtMs = 0L
    }
}
