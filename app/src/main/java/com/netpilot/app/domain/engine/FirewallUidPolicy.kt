package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.FirewallMode
import com.netpilot.app.domain.model.FirewallRule
import com.netpilot.app.domain.model.NetworkType

/**
 * Pure per-UID decision logic used by the userspace forwarder
 * (docs/05-vpn-engine.md §1, FW-02/03).
 */
object FirewallUidPolicy {

    const val UID_INVALID = -1
    const val UID_ROOT = 0
    const val UID_SYSTEM = 1000
    const val UID_DNS = 1051
    const val PROTOCOL_TCP = 6
    const val PROTOCOL_UDP = 17
    const val PORT_DNS = 53
    const val PORT_DOT = 853

    fun isDnsQuery(protocol: Int, dstPort: Int): Boolean =
        ((protocol == PROTOCOL_UDP || protocol == PROTOCOL_TCP) && dstPort == PORT_DNS) ||
            (protocol == PROTOCOL_TCP && dstPort == PORT_DOT)

    fun isAllowed(
        mode: FirewallMode,
        networkType: NetworkType,
        uid: Int,
        packagesForUid: List<String>,
        rulesByPackage: Map<String, FirewallRule>,
        isForeground: Boolean,
        protocol: Int,
        dstPort: Int,
        temporaryAllowedPackages: Set<String> = emptySet(),
        allowForegroundOverride: Boolean = false,
    ): Boolean {
        // System shared UID is always exempt (FW-02).
        if (uid == UID_SYSTEM) return true

        // Temporary update-install bypass: allow all packages sharing the installer/scanner UID.
        if (temporaryAllowedPackages.isNotEmpty() &&
            packagesForUid.any { it in temporaryAllowedPackages }
        ) {
            return true
        }

        // Default system exceptions share a UID with other packages (for example GMS/Play Store).
        // Android cannot route part of a UID outside the TUN, so the whole UID must be allowed.
        if (packagesForUid.any { it in FirewallPolicy.DEFAULT_EXEMPT_PACKAGES }) {
            return true
        }

        // Root / DNS and unknown UIDs: blacklist allows temporarily, whitelist DNS-only.
        if (uid <= UID_INVALID || uid == UID_ROOT || uid == UID_DNS || packagesForUid.isEmpty()) {
            return when (mode) {
                FirewallMode.BLACKLIST -> true
                FirewallMode.WHITELIST -> isDnsQuery(protocol, dstPort)
            }
        }

        return packagesForUid.all { packageName ->
            val rule = rulesByPackage[packageName]
            FirewallPolicy.isAllowed(
                mode = mode,
                networkType = networkType,
                rule = rule,
                isForeground = isForeground,
                isSystemException = packageName == FirewallPolicy.SELF_PACKAGE_NAME ||
                    packageName in FirewallPolicy.DEFAULT_EXEMPT_PACKAGES ||
                    packageName in temporaryAllowedPackages,
                allowForegroundOverride = allowForegroundOverride,
            )
        }
    }
}
