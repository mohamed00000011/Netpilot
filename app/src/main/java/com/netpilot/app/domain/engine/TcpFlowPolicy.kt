package com.netpilot.app.domain.engine

/**
 * Pure TCP forwarder policy helpers (docs/05-vpn-engine.md §5, §6.4).
 * Used by TunForwarder so the FIN timeout and advertised-window rules are unit tested on the JVM.
 */
object TcpFlowPolicy {

    /**
     * A session in a FIN state may only be closed after its buffered download data and
     * unacknowledged segments are delivered. While pending delivery exists the session gets
     * a bounded drain grace instead of the short FIN timeout.
     */
    fun shouldCloseFinSession(
        stateChangedAtMs: Long,
        nowMs: Long,
        finTimeoutMs: Long,
        finDrainTimeoutMs: Long,
        hasPendingDelivery: Boolean,
    ): Boolean {
        val elapsed = nowMs - stateChangedAtMs
        return if (hasPendingDelivery) elapsed > finDrainTimeoutMs else elapsed > finTimeoutMs
    }

    fun hasPendingDelivery(
        downloadQueueBytes: Int,
        unackedSegments: Int,
        uploadQueueBytes: Int = 0,
    ): Boolean = downloadQueueBytes > 0 || unackedSegments > 0 || uploadQueueBytes > 0

    /**
     * Window field advertised to the app. With window scaling the value is rounded DOWN so the
     * peer never believes it may send more than the available upload queue space.
     */
    fun advertisedWindowField(
        availableBytes: Int,
        windowScale: Int,
        wsNegotiated: Boolean,
    ): Int {
        if (availableBytes <= 0) return 0
        return if (wsNegotiated) {
            (availableBytes ushr windowScale.coerceIn(0, 14)).coerceAtMost(0xFFFF)
        } else {
            minOf(availableBytes, 0xFFFF)
        }
    }
}
