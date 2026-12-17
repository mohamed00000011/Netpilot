package com.netpilot.app.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickSetupPlannerTest {

    private val allGranted = SetupPermissionState(
        hasNotificationPermission = true,
        ignoresBatteryOptimizations = true,
        hasVpnPermission = true,
        hasUsageAccess = true,
        hasLocationPermission = true,
    )

    @Test
    fun allGrantedHasNoMissingSteps() {
        assertTrue(QuickSetupPlanner.missingSteps(allGranted).isEmpty())
        assertTrue(allGranted.allGranted)
    }

    @Test
    fun missingStepsKeepTheDocumentedOrder() {
        val state = SetupPermissionState(
            hasNotificationPermission = false,
            ignoresBatteryOptimizations = false,
            hasVpnPermission = false,
            hasUsageAccess = false,
            hasLocationPermission = false,
        )
        assertEquals(
            listOf(
                QuickSetupStep.NOTIFICATIONS,
                QuickSetupStep.BATTERY_OPTIMIZATION,
                QuickSetupStep.VPN_PERMISSION,
                QuickSetupStep.LOCATION,
                QuickSetupStep.USAGE_ACCESS,
            ),
            QuickSetupPlanner.missingSteps(state),
        )
        assertFalse(state.allGranted)
    }

    @Test
    fun onlyMissingPermissionsAreReturned() {
        val state = SetupPermissionState(
            hasNotificationPermission = true,
            ignoresBatteryOptimizations = false,
            hasVpnPermission = true,
            hasUsageAccess = false,
            hasLocationPermission = false,
        )
        assertEquals(
            listOf(
                QuickSetupStep.BATTERY_OPTIMIZATION,
                QuickSetupStep.LOCATION,
                QuickSetupStep.USAGE_ACCESS,
            ),
            QuickSetupPlanner.missingSteps(state),
        )
    }

    @Test
    fun autoStartRequiresAllConditions() {
        val enabled = AutoStartVpnInput(
            autoStartEnabled = true,
            vpnPermissionGranted = true,
            vpnRunning = false,
            manuallyStoppedInSession = false,
        )
        assertTrue(QuickSetupPlanner.shouldAutoStartVpn(enabled))

        assertFalse(QuickSetupPlanner.shouldAutoStartVpn(enabled.copy(autoStartEnabled = false)))
        assertFalse(QuickSetupPlanner.shouldAutoStartVpn(enabled.copy(vpnPermissionGranted = false)))
        assertFalse(QuickSetupPlanner.shouldAutoStartVpn(enabled.copy(vpnRunning = true)))
        assertFalse(QuickSetupPlanner.shouldAutoStartVpn(enabled.copy(manuallyStoppedInSession = true)))
        // A previous user stop or revocation by another VPN app must not be overridden.
        assertFalse(QuickSetupPlanner.shouldAutoStartVpn(enabled.copy(stoppedByUser = true)))
        assertFalse(QuickSetupPlanner.shouldAutoStartVpn(enabled.copy(revokedByAnotherVpn = true)))
    }
}
