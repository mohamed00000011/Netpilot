package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.NetworkSpeedRule
import com.netpilot.app.domain.model.NetworkType

/**
 * Pure Kotlin policy for per-network speed rules and new-network alerts
 * (docs/02-requirements.md SPD-07, SPD-08).
 */
sealed interface NetworkSpeedDecision {
    data object Ignore : NetworkSpeedDecision
    data class ApplyRule(val rule: NetworkSpeedRule) : NetworkSpeedDecision
    data class NotifyNewNetwork(val networkKey: String) : NetworkSpeedDecision
    data object NoAction : NetworkSpeedDecision
}

object NetworkSpeedPolicy {

    private val INVALID_IDENTIFIERS = setOf("", "<unknown ssid>", "0x")

    const val MIN_KBPS = 64
    const val MAX_KBPS = 20_000

    /** Keeps `0` as unlimited for that direction and clamps positive rates to SPD-03 range. */
    fun sanitizeLimitKbps(kbps: Int): Int =
        if (kbps <= 0) 0 else kbps.coerceIn(MIN_KBPS, MAX_KBPS)

    fun buildNetworkKey(networkType: NetworkType?, rawIdentifier: String): String? {
        if (networkType == null) return null
        val cleaned = rawIdentifier.trim().removeSurrounding("\"").trim()
        if (cleaned.lowercase() in INVALID_IDENTIFIERS) return null
        return "${networkType.name}:$cleaned"
    }

    fun evaluateNetworkChange(
        networkKey: String?,
        existingRule: NetworkSpeedRule?,
        alreadyAlertedKeys: Set<String>,
    ): NetworkSpeedDecision {
        if (networkKey.isNullOrBlank()) return NetworkSpeedDecision.Ignore
        if (existingRule != null) {
            return if (existingRule.configuredByUser) {
                NetworkSpeedDecision.ApplyRule(existingRule)
            } else {
                NetworkSpeedDecision.NoAction
            }
        }
        if (networkKey in alreadyAlertedKeys) {
            return NetworkSpeedDecision.NoAction
        }
        return NetworkSpeedDecision.NotifyNewNetwork(networkKey)
    }
}
