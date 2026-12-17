package com.netpilot.app.domain.engine

/** Ordered quick-setup steps (docs/02-requirements.md SET-01). */
enum class QuickSetupStep {
    NOTIFICATIONS,
    BATTERY_OPTIMIZATION,
    VPN_PERMISSION,
    LOCATION,
    USAGE_ACCESS,
}

data class SetupPermissionState(
    val hasNotificationPermission: Boolean,
    val ignoresBatteryOptimizations: Boolean,
    val hasVpnPermission: Boolean,
    val hasUsageAccess: Boolean,
    val hasLocationPermission: Boolean,
) {
    val allGranted: Boolean
        get() = hasNotificationPermission &&
            ignoresBatteryOptimizations &&
            hasVpnPermission &&
            hasUsageAccess &&
            hasLocationPermission
}

data class AutoStartVpnInput(
    val autoStartEnabled: Boolean,
    val vpnPermissionGranted: Boolean,
    val vpnRunning: Boolean,
    val manuallyStoppedInSession: Boolean,
    /** The last stop came from the user (toggle, widget, tile). */
    val stoppedByUser: Boolean = false,
    /** The VPN was revoked because another VPN app started. */
    val revokedByAnotherVpn: Boolean = false,
)

/**
 * Pure decisions for the v1.0.9 quick setup and auto-start experience.
 * Kept free of Android imports so it is unit tested on the JVM.
 */
object QuickSetupPlanner {

    /** Missing steps in the exact order they must be requested. */
    fun missingSteps(state: SetupPermissionState): List<QuickSetupStep> = buildList {
        if (!state.hasNotificationPermission) add(QuickSetupStep.NOTIFICATIONS)
        if (!state.ignoresBatteryOptimizations) add(QuickSetupStep.BATTERY_OPTIMIZATION)
        if (!state.hasVpnPermission) add(QuickSetupStep.VPN_PERMISSION)
        if (!state.hasLocationPermission) add(QuickSetupStep.LOCATION)
        if (!state.hasUsageAccess) add(QuickSetupStep.USAGE_ACCESS)
    }

    /**
     * Auto-start protection when the app opens only if the user enabled auto-start,
     * VPN consent is already granted, protection is not running, the user did not
     * stop it manually during the current app session, and it was not just revoked
     * by another VPN app (starting again would kick that app and ping-pong forever).
     */
    fun shouldAutoStartVpn(input: AutoStartVpnInput): Boolean =
        input.autoStartEnabled &&
            input.vpnPermissionGranted &&
            !input.vpnRunning &&
            !input.manuallyStoppedInSession &&
            !input.stoppedByUser &&
            !input.revokedByAnotherVpn
}
