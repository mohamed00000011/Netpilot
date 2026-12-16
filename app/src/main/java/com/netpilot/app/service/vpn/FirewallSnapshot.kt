package com.netpilot.app.service.vpn

import com.netpilot.app.domain.engine.FirewallPolicy
import com.netpilot.app.domain.engine.FirewallUidPolicy
import com.netpilot.app.domain.model.FirewallMode
import com.netpilot.app.domain.model.FirewallRule
import com.netpilot.app.domain.model.NetworkType

/**
 * Immutable firewall state snapshot shared between service main thread and forwarder.
 * Replaced atomically (@Volatile) on every rules/mode/network change.
 */
data class FirewallSnapshot(
    val mode: FirewallMode = FirewallMode.BLACKLIST,
    val networkType: NetworkType = NetworkType.WIFI,
    val rulesByPackage: Map<String, FirewallRule> = emptyMap(),
    val speedLimitEnabled: Boolean = false,
    val temporaryAllowedPackages: Set<String> = emptySet(),
)

/** Resolved real-app firewall denial used for interactive blocked-attempt notifications. */
data class BlockedAttempt(
    val uid: Int,
    val packageName: String,
    val networkType: NetworkType,
)

class FirewallEvaluator(
    private val snapshotProvider: () -> FirewallSnapshot,
    private val packagesForUid: (Int) -> List<String>,
    private val isForeground: (Int, Long) -> Boolean,
    private val temporaryAllowedPackagesProvider: () -> Set<String> = { emptySet() },
) {
    constructor(
        snapshotProvider: () -> FirewallSnapshot,
        packagesForUid: (Int) -> List<String>,
        isForeground: (Int, Long) -> Boolean,
        temporaryAllowedPackages: Set<String>,
    ) : this(
        snapshotProvider = snapshotProvider,
        packagesForUid = packagesForUid,
        isForeground = isForeground,
        temporaryAllowedPackagesProvider = { temporaryAllowedPackages },
    )
    private fun temporaryAllowed(snapshot: FirewallSnapshot): Set<String> =
        snapshot.temporaryAllowedPackages + temporaryAllowedPackagesProvider()

    fun isAllowed(
        uid: Int,
        protocol: Int,
        dstPort: Int,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val snapshot = snapshotProvider()
        val packages = if (uid <= 0 || uid in SYSTEM_UIDS) emptyList() else packagesForUid(uid)
        return FirewallUidPolicy.isAllowed(
            mode = snapshot.mode,
            networkType = snapshot.networkType,
            uid = uid,
            packagesForUid = packages,
            rulesByPackage = snapshot.rulesByPackage,
            isForeground = isForeground(uid, nowMs),
            protocol = protocol,
            dstPort = dstPort,
            temporaryAllowedPackages = temporaryAllowed(snapshot),
        )
    }

    /**
     * Returns the real app package/network responsible for a blocked connection, or null for
     * unknown/system UIDs (docs/02-requirements.md FW-06, v1.0.10).
     */
    fun blockedAttempt(uid: Int, nowMs: Long): BlockedAttempt? {
        if (uid <= 0 || uid in SYSTEM_UIDS) return null
        val packages = packagesForUid(uid)
        if (packages.isEmpty()) return null
        val snapshot = snapshotProvider()
        val foreground = isForeground(uid, nowMs)
        val temporaryAllowed = temporaryAllowed(snapshot)
        val blockedPackage = packages.firstOrNull { packageName ->
            val rule = snapshot.rulesByPackage[packageName]
            val systemException = packageName in FirewallPolicy.DEFAULT_EXEMPT_PACKAGES ||
                packageName in temporaryAllowed
            !FirewallPolicy.isAllowed(
                mode = snapshot.mode,
                networkType = snapshot.networkType,
                rule = rule,
                isForeground = foreground,
                isSystemException = systemException,
                temporaryAllowedPackages = temporaryAllowed,
            )
        } ?: return null
        return BlockedAttempt(
            uid = uid,
            packageName = blockedPackage,
            networkType = snapshot.networkType,
        )
    }

    private companion object {
        val SYSTEM_UIDS = setOf(
            FirewallUidPolicy.UID_ROOT,
            FirewallUidPolicy.UID_SYSTEM,
            FirewallUidPolicy.UID_DNS,
        )
    }
}
