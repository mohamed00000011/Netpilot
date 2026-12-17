package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.FirewallAppEntry
import com.netpilot.app.domain.model.FirewallRule

/** The four bulk buttons on the firewall screen (docs/02-requirements.md FW-07, FW-08). */
enum class FirewallBulkAction {
    ALLOW_ALL,
    BLOCK_ALL,
    BLOCK_BACKGROUND,
    SMART_CONTROL,
}

data class FirewallBulkPlan(
    /** Rules to persist for the targeted apps (empty when there is nothing to change). */
    val rules: List<FirewallRule>,
    /** New value of `foreground_override_enabled`, or null to leave it unchanged. */
    val foregroundOverride: Boolean?,
)

/**
 * Pure semantics of the firewall bulk actions. Kept in `domain/` so the promised
 * behaviour of each button is unit tested against [FirewallUidPolicy] on the JVM.
 */
object FirewallBulkPolicy {

    /** Every app except Netpilot itself and Android's core exempt services. */
    fun isTarget(entry: FirewallAppEntry): Boolean =
        entry.packageName != FirewallPolicy.SELF_PACKAGE_NAME &&
            entry.packageName !in FirewallPolicy.DEFAULT_EXEMPT_PACKAGES &&
            entry.uid !in FirewallPolicy.DEFAULT_EXEMPT_UIDS

    /** Builds the rule a bulk action stores for one targeted entry. */
    fun target(entry: FirewallAppEntry, action: FirewallBulkAction, updatedAt: Long): FirewallRule {
        val changed = when (action) {
            FirewallBulkAction.ALLOW_ALL ->
                entry.rule.copy(allowWifi = true, allowMobile = true)
            FirewallBulkAction.BLOCK_ALL,
            FirewallBulkAction.SMART_CONTROL,
            -> entry.rule.copy(allowWifi = false, allowMobile = false)
            FirewallBulkAction.BLOCK_BACKGROUND ->
                entry.rule.copy(blockBackground = true)
        }
        return changed.copy(
            packageName = entry.packageName,
            uid = entry.uid,
            isSystemApp = entry.isSystemApp,
            updatedAt = updatedAt,
        )
    }

    /**
     * Resolves everything a bulk action writes:
     * - `ALLOW_ALL`: allow both networks and turn the foreground override off.
     * - `BLOCK_ALL`: block both networks and turn the foreground override off.
     * - `BLOCK_BACKGROUND`: block background traffic only (override untouched).
     * - `SMART_CONTROL`: block both networks and turn the foreground override on, so
     *   the app the user opens stays usable.
     */
    fun plan(
        entries: List<FirewallAppEntry>,
        action: FirewallBulkAction,
        updatedAt: Long,
    ): FirewallBulkPlan {
        val rules = entries
            .asSequence()
            .filter { isTarget(it) }
            .map { target(it, action, updatedAt) }
            .toList()
        val foregroundOverride = when (action) {
            FirewallBulkAction.ALLOW_ALL,
            FirewallBulkAction.BLOCK_ALL,
            -> false
            FirewallBulkAction.SMART_CONTROL -> true
            FirewallBulkAction.BLOCK_BACKGROUND -> null
        }
        return FirewallBulkPlan(rules = rules, foregroundOverride = foregroundOverride)
    }
}
