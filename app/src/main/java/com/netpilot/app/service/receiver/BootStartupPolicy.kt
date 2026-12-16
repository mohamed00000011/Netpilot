package com.netpilot.app.service.receiver

/**
 * Pure decision logic for restoring protection after boot (docs/04-architecture.md §3).
 * Kept free of Android imports so it is unit tested on the JVM.
 */
data class BootStartupInput(
    val autoStartOnBoot: Boolean,
    val vpnWasActive: Boolean,
    val protectionConfigured: Boolean,
    val vpnPermissionGranted: Boolean,
)

data class BootStartupDecision(
    val scheduleSync: Boolean,
    val startVpn: Boolean,
    val notifyManualStart: Boolean,
)

object BootStartupPolicy {

    /**
     * - Periodic sync is always rescheduled.
     * - VPN starts only when auto-start is enabled, protection was wanted
     *   (VPN was active before reboot or a protection feature is configured),
     *   and Android already granted VPN consent.
     * - If consent is missing, a local notification asks for one tap in the app.
     */
    fun decide(input: BootStartupInput): BootStartupDecision {
        val wantsProtection = input.autoStartOnBoot &&
            (input.vpnWasActive || input.protectionConfigured)
        return when {
            !wantsProtection -> BootStartupDecision(
                scheduleSync = true,
                startVpn = false,
                notifyManualStart = false,
            )
            input.vpnPermissionGranted -> BootStartupDecision(
                scheduleSync = true,
                startVpn = true,
                notifyManualStart = false,
            )
            else -> BootStartupDecision(
                scheduleSync = true,
                startVpn = false,
                notifyManualStart = true,
            )
        }
    }
}
