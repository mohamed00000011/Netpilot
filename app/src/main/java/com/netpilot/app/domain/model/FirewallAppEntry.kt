package com.netpilot.app.domain.model

/**
 * Installed application data used to build firewall list entries.
 */
data class FirewallAppInfo(
    val packageName: String,
    val uid: Int,
    val label: String,
    val isSystemApp: Boolean,
    val category: AppCategory = AppCategory.OTHER,
)

/**
 * One row in the firewall screen: real installed app + its effective rule.
 */
data class FirewallAppEntry(
    val packageName: String,
    val uid: Int,
    val label: String,
    val isSystemApp: Boolean,
    val rule: FirewallRule,
    val hasExplicitRule: Boolean,
    val category: AppCategory = AppCategory.OTHER,
)

/**
 * Combined view of firewall mode and all app rules.
 */
data class FirewallRulesView(
    val mode: FirewallMode,
    val entries: List<FirewallAppEntry>,
)
