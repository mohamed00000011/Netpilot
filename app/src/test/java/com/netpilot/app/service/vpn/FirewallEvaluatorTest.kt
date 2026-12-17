package com.netpilot.app.service.vpn

import com.netpilot.app.domain.model.FirewallMode
import com.netpilot.app.domain.model.FirewallRule
import com.netpilot.app.domain.model.NetworkType
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FirewallEvaluatorTest {

    private fun evaluator(
        snapshot: FirewallSnapshot,
        packagesByUid: Map<Int, List<String>>,
        foreground: Boolean = true,
    ) = FirewallEvaluator(
        snapshotProvider = { snapshot },
        packagesForUid = { uid -> packagesByUid[uid].orEmpty() },
        isForeground = { _, _ -> foreground },
    )

    @Test
    fun blacklistBlocksAppOnRuleNetworkOnly() {
        val snapshot = FirewallSnapshot(
            mode = FirewallMode.BLACKLIST,
            networkType = NetworkType.MOBILE,
            rulesByPackage = mapOf(
                "com.example.app" to FirewallRule(
                    packageName = "com.example.app",
                    uid = 10123,
                    allowWifi = true,
                    allowMobile = false,
                ),
            ),
        )
        val eval = evaluator(snapshot, mapOf(10123 to listOf("com.example.app")))
        assertFalse(eval.isAllowed(10123, 6, 443, 0L))
    }

    @Test
    fun blacklistAllowsAppWithoutRule() {
        val eval = evaluator(
            FirewallSnapshot(mode = FirewallMode.BLACKLIST, networkType = NetworkType.WIFI),
            mapOf(10123 to listOf("com.example.app")),
        )
        assertTrue(eval.isAllowed(10123, 6, 443, 0L))
    }

    @Test
    fun whitelistBlocksAppWithoutExplicitAllow() {
        val eval = evaluator(
            FirewallSnapshot(mode = FirewallMode.WHITELIST, networkType = NetworkType.WIFI),
            mapOf(10123 to listOf("com.example.app")),
        )
        assertFalse(eval.isAllowed(10123, 6, 443, 0L))
    }

    @Test
    fun systemUidIsAlwaysAllowed() {
        val eval = evaluator(
            FirewallSnapshot(mode = FirewallMode.WHITELIST, networkType = NetworkType.WIFI),
            emptyMap(),
        )
        assertTrue(eval.isAllowed(1000, 6, 443, 0L))
    }

    @Test
    fun foregroundOverrideAllowsExplicitBlockOnlyWhileForeground() {
        val snapshot = FirewallSnapshot(
            mode = FirewallMode.BLACKLIST,
            networkType = NetworkType.WIFI,
            rulesByPackage = mapOf(
                "com.example.app" to FirewallRule(
                    packageName = "com.example.app",
                    uid = 10123,
                    allowWifi = false,
                ),
            ),
            foregroundOverrideEnabled = true,
        )
        val packages = mapOf(10123 to listOf("com.example.app"))
        assertTrue(evaluator(snapshot, packages, foreground = true).isAllowed(10123, 6, 443, 0L))
        assertFalse(evaluator(snapshot, packages, foreground = false).isAllowed(10123, 6, 443, 0L))
    }

    @Test
    fun foregroundOverrideDoesNotBypassBackgroundBlock() {
        val snapshot = FirewallSnapshot(
            mode = FirewallMode.BLACKLIST,
            networkType = NetworkType.WIFI,
            rulesByPackage = mapOf(
                "com.example.app" to FirewallRule(
                    packageName = "com.example.app",
                    uid = 10123,
                    blockBackground = true,
                ),
            ),
            foregroundOverrideEnabled = true,
        )
        val packages = mapOf(10123 to listOf("com.example.app"))
        assertTrue(evaluator(snapshot, packages, foreground = true).isAllowed(10123, 6, 443, 0L))
        assertFalse(evaluator(snapshot, packages, foreground = false).isAllowed(10123, 6, 443, 0L))
    }

    @Test
    fun backgroundBlockAppliesOnlyWhenNotForeground() {
        val snapshot = FirewallSnapshot(
            mode = FirewallMode.BLACKLIST,
            networkType = NetworkType.WIFI,
            rulesByPackage = mapOf(
                "com.example.app" to FirewallRule(
                    packageName = "com.example.app",
                    uid = 10123,
                    blockBackground = true,
                ),
            ),
        )
        val packages = mapOf(10123 to listOf("com.example.app"))
        assertTrue(evaluator(snapshot, packages, foreground = true).isAllowed(10123, 6, 443, 0L))
        assertFalse(evaluator(snapshot, packages, foreground = false).isAllowed(10123, 6, 443, 0L))
    }
}
