package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.FirewallMode
import com.netpilot.app.domain.model.FirewallRule
import com.netpilot.app.domain.model.NetworkType
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FirewallUidPolicyTest {

    private fun rule(
        pkg: String,
        allowWifi: Boolean = true,
        allowMobile: Boolean = true,
        blockBackground: Boolean = false,
        whitelistAllowed: Boolean = false,
    ) = FirewallRule(
        packageName = pkg,
        uid = 10_100,
        allowWifi = allowWifi,
        allowMobile = allowMobile,
        blockBackground = blockBackground,
        whitelistAllowed = whitelistAllowed,
    )

    @Test
    fun blacklistAllowsByDefaultAndBlocksPerNetwork() {
        assertTrue(
            FirewallUidPolicy.isAllowed(
                FirewallMode.BLACKLIST,
                NetworkType.WIFI,
                uid = 10_100,
                packagesForUid = listOf("com.example.app"),
                rulesByPackage = emptyMap(),
                isForeground = true,
                protocol = 6,
                dstPort = 443,
            ),
        )
        val rules = mapOf("com.example.app" to rule("com.example.app", allowWifi = false))
        assertFalse(
            FirewallUidPolicy.isAllowed(
                FirewallMode.BLACKLIST,
                NetworkType.WIFI,
                10_100,
                listOf("com.example.app"),
                rules,
                isForeground = true,
                protocol = 6,
                dstPort = 443,
            ),
        )
        assertTrue(
            FirewallUidPolicy.isAllowed(
                FirewallMode.BLACKLIST,
                NetworkType.MOBILE,
                10_100,
                listOf("com.example.app"),
                rules,
                isForeground = true,
                protocol = 6,
                dstPort = 443,
            ),
        )
    }

    @Test
    fun whitelistRequiresExplicitAllowAndRespectsBackgroundBlock() {
        val baseArgs = Triple(10_100, listOf("com.example.app"), FirewallMode.WHITELIST)
        assertFalse(
            FirewallUidPolicy.isAllowed(
                baseArgs.third,
                NetworkType.WIFI,
                baseArgs.first,
                baseArgs.second,
                emptyMap(),
                isForeground = true,
                protocol = 6,
                dstPort = 443,
            ),
        )

        val allowed = mapOf(
            "com.example.app" to rule(
                "com.example.app",
                whitelistAllowed = true,
                allowMobile = false,
                blockBackground = true,
            ),
        )
        assertTrue(
            FirewallUidPolicy.isAllowed(
                FirewallMode.WHITELIST,
                NetworkType.WIFI,
                10_100,
                listOf("com.example.app"),
                allowed,
                isForeground = true,
                protocol = 6,
                dstPort = 443,
            ),
        )
        assertFalse(
            FirewallUidPolicy.isAllowed(
                FirewallMode.WHITELIST,
                NetworkType.MOBILE,
                10_100,
                listOf("com.example.app"),
                allowed,
                isForeground = true,
                protocol = 6,
                dstPort = 443,
            ),
        )
        assertFalse(
            FirewallUidPolicy.isAllowed(
                FirewallMode.WHITELIST,
                NetworkType.WIFI,
                10_100,
                listOf("com.example.app"),
                allowed,
                isForeground = false,
                protocol = 6,
                dstPort = 443,
            ),
        )
    }

    @Test
    fun unknownUidPolicyFollowsBlacklistAndWhitelistDnsRules() {
        // Blacklist: unknown UID allowed temporarily.
        assertTrue(
            FirewallUidPolicy.isAllowed(
                FirewallMode.BLACKLIST,
                NetworkType.WIFI,
                FirewallUidPolicy.UID_INVALID,
                emptyList(),
                emptyMap(),
                true,
                6,
                443,
            ),
        )
        // Whitelist: only DNS (UDP/53 and TCP/853) for UID -1.
        assertTrue(FirewallUidPolicy.isAllowed(FirewallMode.WHITELIST, NetworkType.WIFI, -1, emptyList(), emptyMap(), true, 17, 53))
        assertTrue(FirewallUidPolicy.isAllowed(FirewallMode.WHITELIST, NetworkType.WIFI, -1, emptyList(), emptyMap(), true, 6, 53))
        assertTrue(FirewallUidPolicy.isAllowed(FirewallMode.WHITELIST, NetworkType.WIFI, -1, emptyList(), emptyMap(), true, 6, 853))
        assertFalse(FirewallUidPolicy.isAllowed(FirewallMode.WHITELIST, NetworkType.WIFI, -1, emptyList(), emptyMap(), true, 17, 443))
        assertFalse(FirewallUidPolicy.isAllowed(FirewallMode.WHITELIST, NetworkType.WIFI, -1, emptyList(), emptyMap(), true, 6, 443))
    }

    @Test
    fun clonedProfileKeysEnforceRulesIndependentlyFromPrimaryApp() {
        val cloneKey = "clone:1010100:com.example.app"
        val rules = mapOf(
            "com.example.app" to rule("com.example.app", allowWifi = true, whitelistAllowed = true),
            cloneKey to rule(cloneKey, allowWifi = false, whitelistAllowed = false),
        )
        assertTrue(
            FirewallUidPolicy.isAllowed(
                FirewallMode.BLACKLIST, NetworkType.WIFI, 10_100,
                listOf("com.example.app"), rules, isForeground = true, protocol = 6, dstPort = 443,
            ),
        )
        assertFalse(
            FirewallUidPolicy.isAllowed(
                FirewallMode.BLACKLIST, NetworkType.WIFI, 10_101_00,
                listOf(cloneKey), rules, isForeground = true, protocol = 6, dstPort = 443,
            ),
        )
    }

    @Test
    fun systemUidsAndDefaultExemptPackagesAreAllowed() {
        // Evaluator passes an empty package list for system UIDs; UID 1000 stays always allowed.
        assertTrue(
            FirewallUidPolicy.isAllowed(
                FirewallMode.WHITELIST,
                NetworkType.WIFI,
                FirewallUidPolicy.UID_SYSTEM,
                emptyList(),
                emptyMap(),
                isForeground = false,
                protocol = 6,
                dstPort = 443,
            ),
        )
        assertTrue(
            FirewallUidPolicy.isAllowed(
                FirewallMode.WHITELIST,
                NetworkType.WIFI,
                FirewallUidPolicy.UID_ROOT,
                emptyList(),
                emptyMap(),
                isForeground = false,
                protocol = 17,
                dstPort = 53,
            ),
        )
        assertFalse(
            FirewallUidPolicy.isAllowed(
                FirewallMode.WHITELIST,
                NetworkType.WIFI,
                FirewallUidPolicy.UID_DNS,
                emptyList(),
                emptyMap(),
                isForeground = false,
                protocol = 6,
                dstPort = 443,
            ),
        )
        assertTrue(
            FirewallUidPolicy.isAllowed(
                FirewallMode.WHITELIST,
                NetworkType.MOBILE,
                uid = 10_050,
                packagesForUid = listOf("com.google.android.gms"),
                rulesByPackage = mapOf(
                    "com.google.android.gms" to rule("com.google.android.gms", allowWifi = false, allowMobile = false),
                ),
                isForeground = false,
                protocol = 6,
                dstPort = 443,
            ),
        )
    }

    @Test
    fun sharedUidWithDefaultExemptPackageStaysAllowedInWhitelist() {
        val packages = listOf("com.google.android.gms", "com.google.android.gsf")
        assertTrue(
            FirewallUidPolicy.isAllowed(
                FirewallMode.WHITELIST,
                NetworkType.WIFI,
                uid = 10_050,
                packagesForUid = packages,
                rulesByPackage = emptyMap(),
                isForeground = false,
                protocol = 6,
                dstPort = 443,
            ),
        )
    }

    @Test
    fun temporaryAllowedPackageIsAllowedForWholeUid() {
        val rules = mapOf("com.example.app" to rule("com.example.app", allowWifi = false))
        assertTrue(
            FirewallUidPolicy.isAllowed(
                FirewallMode.BLACKLIST, NetworkType.WIFI, 10_100, listOf("com.example.app"), rules,
                isForeground = false, protocol = 6, dstPort = 443,
                temporaryAllowedPackages = setOf("com.example.app"),
            ),
        )
    }

    @Test
    fun foregroundOverrideAppliesToExplicitNetworkBlockOnly() {
        val rules = mapOf("com.example.app" to rule("com.example.app", allowWifi = false))
        assertTrue(
            FirewallUidPolicy.isAllowed(
                FirewallMode.BLACKLIST, NetworkType.WIFI, 10_100, listOf("com.example.app"), rules,
                isForeground = true, protocol = 6, dstPort = 443, allowForegroundOverride = true,
            ),
        )
        assertFalse(
            FirewallUidPolicy.isAllowed(
                FirewallMode.BLACKLIST, NetworkType.WIFI, 10_100, listOf("com.example.app"), rules,
                isForeground = false, protocol = 6, dstPort = 443, allowForegroundOverride = true,
            ),
        )
    }

    @Test
    fun foregroundOverrideAppliesToWhitelistedAppBlockedOnNetwork() {
        val rules = mapOf(
            "com.example.app" to rule(
                "com.example.app",
                whitelistAllowed = true,
                allowWifi = true,
                allowMobile = false,
            ),
        )
        assertTrue(
            FirewallUidPolicy.isAllowed(
                FirewallMode.WHITELIST, NetworkType.MOBILE, 10_100, listOf("com.example.app"), rules,
                isForeground = true, protocol = 6, dstPort = 443, allowForegroundOverride = true,
            ),
        )
        assertFalse(
            FirewallUidPolicy.isAllowed(
                FirewallMode.WHITELIST, NetworkType.MOBILE, 10_100, listOf("com.example.app"), rules,
                isForeground = false, protocol = 6, dstPort = 443, allowForegroundOverride = true,
            ),
        )
        // Default-deny (no rule) follows the same foreground rule when the setting is on.
        assertTrue(
            FirewallUidPolicy.isAllowed(
                FirewallMode.WHITELIST, NetworkType.WIFI, 10_100, listOf("com.example.app"), emptyMap(),
                isForeground = true, protocol = 6, dstPort = 443, allowForegroundOverride = true,
            ),
        )
        assertFalse(
            FirewallUidPolicy.isAllowed(
                FirewallMode.WHITELIST, NetworkType.WIFI, 10_100, listOf("com.example.app"), emptyMap(),
                isForeground = false, protocol = 6, dstPort = 443, allowForegroundOverride = true,
            ),
        )
    }

    @Test
    fun sharedUidAllowsOnlyWhenEveryPackageIsAllowed() {
        val packages = listOf("com.shared.a", "com.shared.b")
        val rules = mapOf(
            "com.shared.a" to rule("com.shared.a"),
            "com.shared.b" to rule("com.shared.b", allowWifi = false),
        )
        assertFalse(
            FirewallUidPolicy.isAllowed(
                FirewallMode.BLACKLIST,
                NetworkType.WIFI,
                uid = 10_200,
                packagesForUid = packages,
                rulesByPackage = rules,
                isForeground = true,
                protocol = 6,
                dstPort = 443,
            ),
        )
        assertTrue(
            FirewallUidPolicy.isAllowed(
                FirewallMode.BLACKLIST,
                NetworkType.MOBILE,
                uid = 10_200,
                packagesForUid = packages,
                rulesByPackage = rules,
                isForeground = true,
                protocol = 6,
                dstPort = 443,
            ),
        )
    }
}
