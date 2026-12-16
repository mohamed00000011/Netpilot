package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.FirewallAppEntry
import com.netpilot.app.domain.model.FirewallAppInfo
import com.netpilot.app.domain.model.FirewallRule

/**
 * Pure merging of installed apps with saved Room rules (docs/07-database-privacy.md §1).
 * Saved default-exempt packages stay visible even if PackageManager no longer lists them
 * with the INTERNET permission, so the four seeded system exceptions are always present.
 */
object FirewallEntryMerger {

    const val DEFAULT_SYSTEM_LABEL = "خدمات النظام الأساسية"

    fun merge(
        installedApps: List<FirewallAppInfo>,
        savedRules: List<FirewallRule>,
    ): List<FirewallAppEntry> {
        val rulesByPackage = savedRules.associateBy { it.packageName }
        val installedByPackage = installedApps.associateBy { it.packageName }
        val result = ArrayList<FirewallAppEntry>(installedApps.size + savedRules.size)

        for (app in installedByPackage.values) {
            val saved = rulesByPackage[app.packageName]
            val effectiveRule = saved?.copy(
                uid = app.uid,
                isSystemApp = app.isSystemApp,
            ) ?: FirewallRule(
                packageName = app.packageName,
                uid = app.uid,
                isSystemApp = app.isSystemApp,
            )
            result.add(
                FirewallAppEntry(
                    packageName = app.packageName,
                    uid = app.uid,
                    label = app.label,
                    isSystemApp = app.isSystemApp,
                    rule = effectiveRule,
                    hasExplicitRule = saved != null,
                    category = app.category,
                ),
            )
        }

        for (rule in rulesByPackage.values) {
            if (rule.packageName in installedByPackage) continue
            if (rule.packageName !in FirewallPolicy.DEFAULT_EXEMPT_PACKAGES) continue
            result.add(
                FirewallAppEntry(
                    packageName = rule.packageName,
                    uid = rule.uid,
                    label = DEFAULT_SYSTEM_LABEL,
                    isSystemApp = true,
                    rule = rule.copy(isSystemApp = true),
                    hasExplicitRule = true,
                ),
            )
        }

        return result.sortedWith(
            compareBy<FirewallAppEntry> { it.isSystemApp }
                .thenBy { it.label.lowercase() }
                .thenBy { it.packageName },
        )
    }
}
