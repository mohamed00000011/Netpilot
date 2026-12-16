package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.FirewallMode
import com.netpilot.app.domain.model.FirewallRule
import com.netpilot.app.domain.model.NetworkType

/**
 * Pure firewall decision table (docs/02-requirements.md FW-01..FW-03,
 * docs/05-vpn-engine.md §1).
 *
 * - BLACKLIST: an app is allowed unless a rule blocks it.
 * - WHITELIST: an app is blocked unless a rule explicitly allows it
 *   (whitelistAllowed = true) and the current network is allowed.
 * - System exceptions are always allowed.
 * - blockBackground blocks an app when it is not in the foreground.
 */
object FirewallPolicy {

    val DEFAULT_EXEMPT_PACKAGES = setOf(
        "com.android.systemui",
        "com.google.android.gms",
        "com.android.vending",
        "com.android.providers.downloads",
    )

    val DEFAULT_EXEMPT_UIDS = setOf(0, 1000, 1051)

    fun isAllowed(
        mode: FirewallMode,
        networkType: NetworkType,
        rule: FirewallRule?,
        isForeground: Boolean,
        isSystemException: Boolean = false,
    ): Boolean {
        if (isSystemException) return true
        if (rule != null && rule.packageName in DEFAULT_EXEMPT_PACKAGES) return true

        val networkAllowed = when (mode) {
            FirewallMode.BLACKLIST -> {
                if (rule == null) true else allowOnNetwork(rule, networkType)
            }
            FirewallMode.WHITELIST -> {
                if (rule == null || !rule.whitelistAllowed) false else allowOnNetwork(rule, networkType)
            }
        }
        if (!networkAllowed) return false
        if (rule != null && rule.blockBackground && !isForeground) return false
        return true
    }

    private fun allowOnNetwork(rule: FirewallRule, networkType: NetworkType): Boolean =
        when (networkType) {
            NetworkType.WIFI -> rule.allowWifi
            NetworkType.MOBILE -> rule.allowMobile
        }
}
