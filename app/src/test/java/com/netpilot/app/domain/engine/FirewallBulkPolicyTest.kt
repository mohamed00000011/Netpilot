package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.FirewallAppEntry
import com.netpilot.app.domain.model.FirewallMode
import com.netpilot.app.domain.model.FirewallRule
import com.netpilot.app.domain.model.NetworkType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FirewallBulkPolicyTest {

    private val appUid = 10_100
    private val appPackage = "com.example.app"

    private fun entry(
        packageName: String = appPackage,
        uid: Int = appUid,
        rule: FirewallRule = FirewallRule(packageName = packageName, uid = uid),
    ) = FirewallAppEntry(
        packageName = packageName,
        uid = uid,
        label = packageName,
        isSystemApp = false,
        rule = rule,
        hasExplicitRule = true,
    )

    /** Runs the plan and evaluates the resulting rules with the real engine policy. */
    private fun isAllowedAfter(
        action: FirewallBulkAction,
        foreground: Boolean,
        networkType: NetworkType = NetworkType.WIFI,
        entries: List<FirewallAppEntry> = listOf(entry()),
        packagesForUid: Map<Int, List<String>> = mapOf(appUid to listOf(appPackage)),
    ): Boolean {
        val plan = FirewallBulkPolicy.plan(entries, action, updatedAt = 1L)
        return FirewallUidPolicy.isAllowed(
            mode = FirewallMode.BLACKLIST,
            networkType = networkType,
            uid = appUid,
            packagesForUid = packagesForUid[appUid].orEmpty(),
            rulesByPackage = plan.rules.associateBy { it.packageName },
            isForeground = foreground,
            protocol = FirewallUidPolicy.PROTOCOL_TCP,
            dstPort = 443,
            allowForegroundOverride = plan.foregroundOverride == true,
        )
    }

    @Test
    fun allowAllUnblocksBothNetworksAndLeavesBackgroundBlockAlone() {
        val blocked = entry(
            rule = FirewallRule(
                packageName = appPackage,
                uid = appUid,
                allowWifi = false,
                allowMobile = false,
                blockBackground = true,
            ),
        )
        val plan = FirewallBulkPolicy.plan(listOf(blocked), FirewallBulkAction.ALLOW_ALL, 5L)
        val rule = plan.rules.single()
        assertTrue(rule.allowWifi)
        assertTrue(rule.allowMobile)
        assertTrue(rule.blockBackground)
        assertEquals(5L, rule.updatedAt)
        assertEquals(false, plan.foregroundOverride)
    }

    @Test
    fun blockAllBlocksForegroundAndBackgroundOnBothNetworks() {
        for (network in NetworkType.entries) {
            assertFalse(isAllowedAfter(FirewallBulkAction.BLOCK_ALL, foreground = true, networkType = network))
            assertFalse(isAllowedAfter(FirewallBulkAction.BLOCK_ALL, foreground = false, networkType = network))
        }
        assertEquals(false, FirewallBulkPolicy.plan(listOf(entry()), FirewallBulkAction.BLOCK_ALL, 1L).foregroundOverride)
    }

    @Test
    fun blockBackgroundKeepsForegroundWorkingButCutsBackground() {
        for (network in NetworkType.entries) {
            assertTrue(isAllowedAfter(FirewallBulkAction.BLOCK_BACKGROUND, foreground = true, networkType = network))
            assertFalse(isAllowedAfter(FirewallBulkAction.BLOCK_BACKGROUND, foreground = false, networkType = network))
        }
        // The override setting is untouched by this action.
        assertNull(FirewallBulkPolicy.plan(listOf(entry()), FirewallBulkAction.BLOCK_BACKGROUND, 1L).foregroundOverride)
    }

    @Test
    fun smartControlAllowsOnlyTheForegroundApp() {
        for (network in NetworkType.entries) {
            assertTrue(isAllowedAfter(FirewallBulkAction.SMART_CONTROL, foreground = true, networkType = network))
            assertFalse(isAllowedAfter(FirewallBulkAction.SMART_CONTROL, foreground = false, networkType = network))
        }
        assertEquals(true, FirewallBulkPolicy.plan(listOf(entry()), FirewallBulkAction.SMART_CONTROL, 1L).foregroundOverride)
    }

    @Test
    fun exemptServicesAndSelfAreNeverTargeted() {
        val entries = listOf(
            entry(),
            entry(packageName = "com.google.android.gms", uid = 10_050),
            entry(packageName = "com.android.systemui", uid = 10_060),
            entry(packageName = "uid:1000", uid = 1000),
            entry(packageName = FirewallPolicy.SELF_PACKAGE_NAME, uid = 10_099),
        )
        for (action in FirewallBulkAction.entries) {
            val plan = FirewallBulkPolicy.plan(entries, action, 1L)
            assertEquals("action=$action", listOf(appPackage), plan.rules.map { it.packageName })
        }
    }

    @Test
    fun emptyEntriesProduceAnEmptyPlan() {
        for (action in FirewallBulkAction.entries) {
            val plan = FirewallBulkPolicy.plan(emptyList(), action, 1L)
            assertTrue(plan.rules.isEmpty())
        }
    }

    @Test
    fun sharedUidIsBlockedWhenAnyOfItsPackagesIsBlocked() {
        val sharedA = entry(packageName = "com.shared.a", uid = 10_300)
        val sharedB = entry(packageName = "com.shared.b", uid = 10_300)
        val plan = FirewallBulkPolicy.plan(
            listOf(sharedA, sharedB),
            FirewallBulkAction.BLOCK_ALL,
            1L,
        )
        assertEquals(2, plan.rules.size)
        assertFalse(
            FirewallUidPolicy.isAllowed(
                mode = FirewallMode.BLACKLIST,
                networkType = NetworkType.WIFI,
                uid = 10_300,
                packagesForUid = listOf("com.shared.a", "com.shared.b"),
                rulesByPackage = plan.rules.associateBy { it.packageName },
                isForeground = true,
                protocol = FirewallUidPolicy.PROTOCOL_TCP,
                dstPort = 443,
            ),
        )
    }
}
