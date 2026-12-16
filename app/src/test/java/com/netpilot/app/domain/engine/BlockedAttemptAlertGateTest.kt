package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.NetworkType
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlockedAttemptAlertGateTest {

    @Test
    fun alertsOncePerPackageAndNetworkDuringCooldown() {
        val gate = BlockedAttemptAlertGate()
        val start = 1_000_000L
        assertTrue(gate.tryNotify("com.example.app", NetworkType.WIFI, start))
        assertFalse(gate.tryNotify("com.example.app", NetworkType.WIFI, start + 1L))
        assertFalse(
            gate.tryNotify(
                "com.example.app",
                NetworkType.WIFI,
                start + BlockedAttemptAlertGate.ALERT_COOLDOWN_MS - 1L,
            ),
        )
        assertTrue(
            gate.tryNotify(
                "com.example.app",
                NetworkType.WIFI,
                start + BlockedAttemptAlertGate.ALERT_COOLDOWN_MS,
            ),
        )
    }

    @Test
    fun cooldownIsSeparatePerNetworkAndPerPackage() {
        val gate = BlockedAttemptAlertGate()
        assertTrue(gate.tryNotify("com.example.app", NetworkType.WIFI, 0L))
        assertFalse(gate.tryNotify("com.example.app", NetworkType.WIFI, 1L))

        // Same package on mobile data is a separate key.
        assertTrue(gate.tryNotify("com.example.app", NetworkType.MOBILE, 1L))
        assertFalse(gate.tryNotify("com.example.app", NetworkType.MOBILE, 2L))

        // Another package on Wi-Fi is a separate key.
        assertTrue(gate.tryNotify("com.example.other", NetworkType.WIFI, 1L))
    }

    @Test
    fun rejectMutesForThirtyMinutes() {
        val gate = BlockedAttemptAlertGate()
        val start = 5_000_000L
        gate.muteAfterReject("com.example.app", NetworkType.WIFI, start)
        assertTrue(gate.isMuted("com.example.app", NetworkType.WIFI, start))
        assertFalse(gate.isMuted("com.example.app", NetworkType.MOBILE, start))
        assertFalse(
            gate.tryNotify(
                "com.example.app",
                NetworkType.WIFI,
                start + BlockedAttemptAlertGate.REJECT_MUTE_MS - 1L,
            ),
        )
        assertTrue(
            gate.tryNotify(
                "com.example.app",
                NetworkType.WIFI,
                start + BlockedAttemptAlertGate.REJECT_MUTE_MS,
            ),
        )
    }

    @Test
    fun allowClearsMuteImmediately() {
        val gate = BlockedAttemptAlertGate()
        val start = 9_000_000L
        gate.muteAfterReject("com.example.app", NetworkType.MOBILE, start)
        assertFalse(gate.tryNotify("com.example.app", NetworkType.MOBILE, start + 1L))
        gate.clear("com.example.app", NetworkType.MOBILE)
        assertTrue(gate.tryNotify("com.example.app", NetworkType.MOBILE, start + 2L))
    }

    @Test
    fun blankPackageIsNeverNotified() {
        val gate = BlockedAttemptAlertGate()
        assertFalse(gate.tryNotify("", NetworkType.WIFI, 0L))
        assertFalse(gate.tryNotify("   ", NetworkType.WIFI, 0L))
    }

    @Test(expected = IllegalArgumentException::class)
    fun negativeCooldownDurationThrows() {
        BlockedAttemptAlertGate(alertCooldownMs = -1L)
    }

    @Test
    fun handlesNearMaxTimestampWithoutOverflowAndClearAllResets() {
        val gate = BlockedAttemptAlertGate()
        assertTrue(gate.tryNotify("com.example.app", NetworkType.WIFI, Long.MAX_VALUE - 10L))
        assertFalse(gate.tryNotify("com.example.app", NetworkType.WIFI, Long.MAX_VALUE - 5L))
        gate.clearAll()
        assertTrue(gate.tryNotify("com.example.app", NetworkType.WIFI, Long.MAX_VALUE - 5L))
    }
}
