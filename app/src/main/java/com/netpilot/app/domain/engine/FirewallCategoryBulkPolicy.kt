package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.AppCategory
import com.netpilot.app.domain.model.FirewallAppEntry
import com.netpilot.app.domain.model.FirewallMode
import com.netpilot.app.domain.model.FirewallRule

/**
 * Pure category filtering and bulk mobile-data rule generation for FirewallScreen
 * (docs/02-requirements.md FW-05).
 */
object FirewallCategoryBulkPolicy {

    fun filterByCategory(
        entries: List<FirewallAppEntry>,
        category: AppCategory?,
    ): List<FirewallAppEntry> {
        if (category == null) return entries
        return entries.filter { it.category == category }
    }

    fun buildBulkMobileRules(
        entries: List<FirewallAppEntry>,
        category: AppCategory,
        allowMobile: Boolean,
        mode: FirewallMode,
        nowMs: Long,
    ): List<FirewallRule> {
        return entries
            .asSequence()
            .filter { it.category == category }
            .filter { entry ->
                allowMobile || (
                    entry.packageName != FirewallPolicy.SELF_PACKAGE_NAME &&
                        entry.packageName !in FirewallPolicy.DEFAULT_EXEMPT_PACKAGES &&
                        entry.uid !in FirewallPolicy.DEFAULT_EXEMPT_UIDS
                    )
            }
            .map { entry ->
                val rule = entry.rule
                val updated = if (mode == FirewallMode.WHITELIST) {
                    if (allowMobile) {
                        val base = if (!rule.whitelistAllowed) {
                            rule.copy(allowWifi = false, allowMobile = true, whitelistAllowed = true)
                        } else {
                            rule.copy(allowMobile = true, whitelistAllowed = true)
                        }
                        base
                    } else {
                        rule.copy(allowMobile = false)
                    }
                } else {
                    rule.copy(allowMobile = allowMobile)
                }
                updated.copy(
                    packageName = entry.packageName,
                    uid = entry.uid,
                    isSystemApp = entry.isSystemApp,
                    updatedAt = nowMs,
                )
            }
            .toList()
    }
}
