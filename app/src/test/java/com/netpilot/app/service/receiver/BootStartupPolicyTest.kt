package com.netpilot.app.service.receiver

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BootStartupPolicyTest {

    @Test
    fun startsVpnWhenAutoStartEnabledWasActiveAndPermissionGranted() {
        val decision = BootStartupPolicy.decide(
            BootStartupInput(
                autoStartOnBoot = true,
                vpnWasActive = true,
                protectionConfigured = false,
                vpnPermissionGranted = true,
            ),
        )
        assertTrue(decision.scheduleSync)
        assertTrue(decision.startVpn)
        assertFalse(decision.notifyManualStart)
    }

    @Test
    fun startsVpnWhenSpeedLimitConfiguredEvenIfVpnWasInactive() {
        val decision = BootStartupPolicy.decide(
            BootStartupInput(
                autoStartOnBoot = true,
                vpnWasActive = false,
                protectionConfigured = true,
                vpnPermissionGranted = true,
            ),
        )
        assertTrue(decision.startVpn)
        assertFalse(decision.notifyManualStart)
    }

    @Test
    fun notifiesWhenProtectionWantedButPermissionMissing() {
        val decision = BootStartupPolicy.decide(
            BootStartupInput(
                autoStartOnBoot = true,
                vpnWasActive = true,
                protectionConfigured = false,
                vpnPermissionGranted = false,
            ),
        )
        assertTrue(decision.scheduleSync)
        assertFalse(decision.startVpn)
        assertTrue(decision.notifyManualStart)
    }

    @Test
    fun doesNothingButRescheduleSyncWhenAutoStartDisabled() {
        val decision = BootStartupPolicy.decide(
            BootStartupInput(
                autoStartOnBoot = false,
                vpnWasActive = true,
                protectionConfigured = true,
                vpnPermissionGranted = true,
            ),
        )
        assertTrue(decision.scheduleSync)
        assertFalse(decision.startVpn)
        assertFalse(decision.notifyManualStart)
    }

    @Test
    fun doesNothingButRescheduleSyncWhenNoProtectionWasWanted() {
        val decision = BootStartupPolicy.decide(
            BootStartupInput(
                autoStartOnBoot = true,
                vpnWasActive = false,
                protectionConfigured = false,
                vpnPermissionGranted = true,
            ),
        )
        assertTrue(decision.scheduleSync)
        assertFalse(decision.startVpn)
        assertFalse(decision.notifyManualStart)
    }
}
