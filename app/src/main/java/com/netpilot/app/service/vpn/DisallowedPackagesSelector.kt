package com.netpilot.app.service.vpn

import com.netpilot.app.domain.engine.FirewallPolicy
import com.netpilot.app.domain.model.FirewallAppInfo
import com.netpilot.app.domain.model.FirewallMode
import com.netpilot.app.domain.model.FirewallRule
import com.netpilot.app.domain.model.NetworkType

/**
 * Pure selector for VpnService.Builder.addDisallowedApplication in Firewall-Only mode
 * (docs/05-vpn-engine.md §1, docs/03-android-feasibility.md §2ز).
 *
 * An app bypasses the TUN only when every package sharing its UID is allowed on the
 * current network, has no active background block, and speed shaping is off.
 */
object DisallowedPackagesSelector {

    fun select(
        installedApps: List<FirewallAppInfo>,
        rules: List<FirewallRule>,
        mode: FirewallMode,
        networkType: NetworkType,
        speedLimitEnabled: Boolean,
        selfPackage: String,
        allPackagesByUid: Map<Int, List<String>> = emptyMap(),
        temporaryAllowedPackages: Set<String> = emptySet(),
    ): Set<String> {
        if (speedLimitEnabled) {
            val result = LinkedHashSet<String>()
            result.add(selfPackage)
            result.addAll(temporaryAllowedPackages)
            return result
        }

        val rulesByPackage = rules.associateBy { it.packageName }
        val appsByUid = LinkedHashMap<Int, MutableList<FirewallAppInfo>>()
        for (app in installedApps) {
            if (app.packageName == selfPackage) continue
            appsByUid.getOrPut(app.uid) { ArrayList() }.add(app)
        }

        val disallowed = LinkedHashSet<String>()
        disallowed.add(selfPackage)
        for ((uid, apps) in appsByUid) {
            if (uid <= 0 || uid in SYSTEM_UIDS) continue
            val groupPackages = LinkedHashSet<String>()
            apps.forEach { groupPackages.add(it.packageName) }
            allPackagesByUid[uid]?.let { groupPackages.addAll(it) }
            groupPackages.remove(selfPackage)
            if (groupPackages.isEmpty()) continue

            val allAllowedAlways = groupPackages.any { it in temporaryAllowedPackages } ||
                groupPackages.any { it in FirewallPolicy.DEFAULT_EXEMPT_PACKAGES } ||
                groupPackages.all { packageName ->
                packageNameAllowedAlways(
                    packageName = packageName,
                    uid = uid,
                    rulesByPackage = rulesByPackage,
                    mode = mode,
                    networkType = networkType,
                    temporaryAllowedPackages = temporaryAllowedPackages,
                )
            }
            if (allAllowedAlways) {
                disallowed.addAll(groupPackages)
            }
        }
        disallowed.addAll(temporaryAllowedPackages)
        return disallowed
    }

    private fun packageNameAllowedAlways(
        packageName: String,
        uid: Int,
        rulesByPackage: Map<String, FirewallRule>,
        mode: FirewallMode,
        networkType: NetworkType,
        temporaryAllowedPackages: Set<String> = emptySet(),
    ): Boolean {
        val rule = rulesByPackage[packageName]
        val systemException = uid in FirewallPolicy.DEFAULT_EXEMPT_UIDS ||
            packageName in FirewallPolicy.DEFAULT_EXEMPT_PACKAGES ||
            packageName in temporaryAllowedPackages
        val foregroundAllowed = FirewallPolicy.isAllowed(
            mode = mode,
            networkType = networkType,
            rule = rule,
            isForeground = true,
            isSystemException = systemException,
            temporaryAllowedPackages = temporaryAllowedPackages,
        )
        if (!foregroundAllowed) return false
        if (!systemException && rule?.blockBackground == true) return false
        return true
    }

    private val SYSTEM_UIDS = FirewallPolicy.DEFAULT_EXEMPT_UIDS
}
