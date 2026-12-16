package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.NetworkType

sealed interface WifiDropGuardDecision {
    /** Throttle download/upload immediately to [limitKbps] without altering saved Wi-Fi rules. */
    data class ActivateGuard(val limitKbps: Int) : WifiDropGuardDecision
    data object NoAction : WifiDropGuardDecision
}

/**
 * Pure transition detector for Wi-Fi Drop -> Mobile Guard
 * (docs/02-requirements.md SPD-09, docs/05-vpn-engine.md §6.10).
 */
object WifiDropGuardPolicy {
    const val GUARD_LIMIT_KBPS = 64

    fun evaluate(
        previousType: NetworkType?,
        currentType: NetworkType?,
        guardEnabled: Boolean,
        vpnActive: Boolean,
    ): WifiDropGuardDecision {
        if (!guardEnabled || !vpnActive) return WifiDropGuardDecision.NoAction
        if (previousType == NetworkType.WIFI && currentType == NetworkType.MOBILE) {
            return WifiDropGuardDecision.ActivateGuard(GUARD_LIMIT_KBPS)
        }
        return WifiDropGuardDecision.NoAction
    }
}
