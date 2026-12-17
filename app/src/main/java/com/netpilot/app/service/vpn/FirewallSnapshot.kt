package com.netpilot.app.service.vpn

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
    val temporaryAllowedPackages: Set<String> = emptySet(),
    val foregroundOverrideEnabled: Boolean = false,
)

class FirewallEvaluator(
    private val snapshotProvider: () -> FirewallSnapshot,
    private val packagesForUid: (Int) -> List<String>,
    private val isForeground: (Int, Long) -> Boolean,
) {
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
            temporaryAllowedPackages = snapshot.temporaryAllowedPackages,
            allowForegroundOverride = snapshot.foregroundOverrideEnabled,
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
