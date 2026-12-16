package com.netpilot.app.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TcpFlowPolicyTest {

    @Test
    fun finWithoutPendingDataClosesAfterFinTimeout() {
        assertFalse(
            TcpFlowPolicy.shouldCloseFinSession(
                stateChangedAtMs = 1_000L,
                nowMs = 10_999L,
                finTimeoutMs = 10_000L,
                finDrainTimeoutMs = 120_000L,
                hasPendingDelivery = false,
            ),
        )
        assertTrue(
            TcpFlowPolicy.shouldCloseFinSession(
                stateChangedAtMs = 1_000L,
                nowMs = 11_001L,
                finTimeoutMs = 10_000L,
                finDrainTimeoutMs = 120_000L,
                hasPendingDelivery = false,
            ),
        )
    }

    @Test
    fun finWithPendingDataGetsDrainGraceInsteadOfBeingCut() {
        // A server FIN arrived 30 s ago but buffered download data is still draining.
        assertFalse(
            TcpFlowPolicy.shouldCloseFinSession(
                stateChangedAtMs = 1_000L,
                nowMs = 31_000L,
                finTimeoutMs = 10_000L,
                finDrainTimeoutMs = 120_000L,
                hasPendingDelivery = true,
            ),
        )
        // The drain grace is still bounded so a stuck session cannot live forever.
        assertTrue(
            TcpFlowPolicy.shouldCloseFinSession(
                stateChangedAtMs = 1_000L,
                nowMs = 121_001L,
                finTimeoutMs = 10_000L,
                finDrainTimeoutMs = 120_000L,
                hasPendingDelivery = true,
            ),
        )
    }

    @Test
    fun pendingDeliveryCoversDownloadQueueAndUnackedSegments() {
        assertFalse(TcpFlowPolicy.hasPendingDelivery(downloadQueueBytes = 0, unackedSegments = 0))
        assertTrue(TcpFlowPolicy.hasPendingDelivery(downloadQueueBytes = 1, unackedSegments = 0))
        assertTrue(TcpFlowPolicy.hasPendingDelivery(downloadQueueBytes = 0, unackedSegments = 1))
        assertTrue(
            TcpFlowPolicy.hasPendingDelivery(
                downloadQueueBytes = 0,
                unackedSegments = 0,
                uploadQueueBytes = 1,
            ),
        )
    }

    @Test
    fun windowFieldWithoutScalingIsCappedToSixteenBits() {
        assertEquals(0, TcpFlowPolicy.advertisedWindowField(0, 0, wsNegotiated = false))
        assertEquals(0, TcpFlowPolicy.advertisedWindowField(-10, 0, wsNegotiated = false))
        assertEquals(1000, TcpFlowPolicy.advertisedWindowField(1000, 0, wsNegotiated = false))
        assertEquals(0xFFFF, TcpFlowPolicy.advertisedWindowField(64 * 1024, 0, wsNegotiated = false))
    }

    @Test
    fun scaledWindowRoundsDownAndNeverUp() {
        // 256 KB with scale 7 -> 2048 (2048 * 128 = 256 KB exactly).
        assertEquals(2048, TcpFlowPolicy.advertisedWindowField(256 * 1024, 7, wsNegotiated = true))
        // 16 KB with scale 7 -> 128.
        assertEquals(128, TcpFlowPolicy.advertisedWindowField(16 * 1024, 7, wsNegotiated = true))
        // Available space smaller than one scale unit advertises 0 instead of rounding up.
        assertEquals(0, TcpFlowPolicy.advertisedWindowField(100, 7, wsNegotiated = true))
        // 64 * 128 = 8192 <= 8200 so the advertised window never exceeds available space.
        assertEquals(64, TcpFlowPolicy.advertisedWindowField(8200, 7, wsNegotiated = true))
    }
}
