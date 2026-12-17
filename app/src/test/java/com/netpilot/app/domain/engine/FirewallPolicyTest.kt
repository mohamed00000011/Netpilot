package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.FirewallMode
import com.netpilot.app.domain.model.FirewallRule
import com.netpilot.app.domain.model.NetworkType
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FirewallPolicyTest {

    private fun rule(
        packageName: String = "com.example.app",
        allowWifi: Boolean = true,
        allowMobile: Boolean = true,
        blockBackground: Boolean = false,
        whitelistAllowed: Boolean = true,
    ) = FirewallRule(
        packageName = packageName,
        uid = 10100,
        allowWifi = allowWifi,
        allowMobile = allowMobile,
        blockBackground = blockBackground,
        whitelistAllowed = whitelistAllowed,
    )

    @Test
    fun blacklistAllowsAppWithoutRule() {
        assertTrue(FirewallPolicy.isAllowed(FirewallMode.BLACKLIST, NetworkType.WIFI, null, isForeground = true))
        assertTrue(FirewallPolicy.isAllowed(FirewallMode.BLACKLIST, NetworkType.MOBILE, null, isForeground = false))
    }

    @Test
    fun blacklistBlocksPerNetwork() {
        val r = rule(allowWifi = false, allowMobile = true)
        assertFalse(FirewallPolicy.isAllowed(FirewallMode.BLACKLIST, NetworkType.WIFI, r, isForeground = true))
        assertTrue(FirewallPolicy.isAllowed(FirewallMode.BLACKLIST, NetworkType.MOBILE, r, isForeground = true))
    }

    @Test
    fun whitelistBlocksAppWithoutRule() {
        assertFalse(FirewallPolicy.isAllowed(FirewallMode.WHITELIST, NetworkType.WIFI, null, isForeground = true))
        assertFalse(FirewallPolicy.isAllowed(FirewallMode.WHITELIST, NetworkType.MOBILE, null, isForeground = true))
    }

    @Test
    fun whitelistRequiresExplicitAllowAndNetworkAllow() {
        val notExplicit = rule(whitelistAllowed = false, allowWifi = true, allowMobile = true)
        assertFalse(FirewallPolicy.isAllowed(FirewallMode.WHITELIST, NetworkType.WIFI, notExplicit, isForeground = true))

        val wifiOnly = rule(whitelistAllowed = true, allowWifi = true, allowMobile = false)
        assertTrue(FirewallPolicy.isAllowed(FirewallMode.WHITELIST, NetworkType.WIFI, wifiOnly, isForeground = true))
        assertFalse(FirewallPolicy.isAllowed(FirewallMode.WHITELIST, NetworkType.MOBILE, wifiOnly, isForeground = true))
    }

    @Test
    fun blockBackgroundAppliesOnlyOutsideForeground() {
        val r = rule(blockBackground = true)
        assertTrue(FirewallPolicy.isAllowed(FirewallMode.BLACKLIST, NetworkType.WIFI, r, isForeground = true))
        assertFalse(FirewallPolicy.isAllowed(FirewallMode.BLACKLIST, NetworkType.WIFI, r, isForeground = false))

        assertTrue(FirewallPolicy.isAllowed(FirewallMode.WHITELIST, NetworkType.MOBILE, r, isForeground = true))
        assertFalse(FirewallPolicy.isAllowed(FirewallMode.WHITELIST, NetworkType.MOBILE, r, isForeground = false))
    }

    @Test
    fun foregroundOverrideAllowsExplicitNetworkBlockOnlyWhileForeground() {
        val blockedOnWifi = rule(allowWifi = false, allowMobile = true)
        assertTrue(
            FirewallPolicy.isAllowed(
                FirewallMode.BLACKLIST, NetworkType.WIFI, blockedOnWifi,
                isForeground = true, allowForegroundOverride = true,
            ),
        )
        assertFalse(
            FirewallPolicy.isAllowed(
                FirewallMode.BLACKLIST, NetworkType.WIFI, blockedOnWifi,
                isForeground = false, allowForegroundOverride = true,
            ),
        )
        assertFalse(
            FirewallPolicy.isAllowed(
                FirewallMode.BLACKLIST, NetworkType.WIFI, blockedOnWifi,
                isForeground = true, allowForegroundOverride = false,
            ),
        )
    }

    @Test
    fun foregroundOverrideAlsoAppliesToWhitelistDefaultDeny() {
        // No rule in whitelist mode: allowed only while foreground when the setting is on.
        assertTrue(
            FirewallPolicy.isAllowed(
                FirewallMode.WHITELIST, NetworkType.WIFI, null,
                isForeground = true, allowForegroundOverride = true,
            ),
        )
        assertFalse(
            FirewallPolicy.isAllowed(
                FirewallMode.WHITELIST, NetworkType.WIFI, null,
                isForeground = false, allowForegroundOverride = true,
            ),
        )
        assertFalse(
            FirewallPolicy.isAllowed(
                FirewallMode.WHITELIST, NetworkType.WIFI, null,
                isForeground = true, allowForegroundOverride = false,
            ),
        )
        // Rule exists but the app was never whitelisted: same foreground rule.
        val notWhitelisted = rule(whitelistAllowed = false, allowWifi = false)
        assertTrue(
            FirewallPolicy.isAllowed(
                FirewallMode.WHITELIST, NetworkType.WIFI, notWhitelisted,
                isForeground = true, allowForegroundOverride = true,
            ),
        )
        assertFalse(
            FirewallPolicy.isAllowed(
                FirewallMode.WHITELIST, NetworkType.WIFI, notWhitelisted,
                isForeground = false, allowForegroundOverride = true,
            ),
        )
        // Whitelisted app explicitly blocked on this network: override applies in foreground.
        val wifiOnly = rule(whitelistAllowed = true, allowWifi = true, allowMobile = false)
        assertTrue(
            FirewallPolicy.isAllowed(
                FirewallMode.WHITELIST, NetworkType.MOBILE, wifiOnly,
                isForeground = true, allowForegroundOverride = true,
            ),
        )
        assertFalse(
            FirewallPolicy.isAllowed(
                FirewallMode.WHITELIST, NetworkType.MOBILE, wifiOnly,
                isForeground = false, allowForegroundOverride = true,
            ),
        )
    }

    @Test
    fun temporaryAllowedPackageBypassesItsBlockingRule() {
        val blocked = rule(allowWifi = false, allowMobile = false)
        assertFalse(FirewallPolicy.isAllowed(FirewallMode.BLACKLIST, NetworkType.WIFI, blocked, isForeground = false))
        assertTrue(
            FirewallPolicy.isAllowed(
                FirewallMode.BLACKLIST, NetworkType.WIFI, blocked,
                isForeground = false,
                temporaryAllowedPackages = setOf(blocked.packageName),
            ),
        )
    }

    @Test
    fun systemExceptionsAreAlwaysAllowed() {
        val blocked = rule(allowWifi = false, allowMobile = false, blockBackground = true, whitelistAllowed = false)
        assertTrue(FirewallPolicy.isAllowed(FirewallMode.WHITELIST, NetworkType.WIFI, blocked, isForeground = false, isSystemException = true))
        assertTrue(FirewallPolicy.isAllowed(FirewallMode.BLACKLIST, NetworkType.MOBILE, blocked, isForeground = false, isSystemException = true))
    }

    @Test
    fun defaultExemptPackagesAreAllowedEvenInWhitelist() {
        for (pkg in listOf("com.netpilot.app", "com.android.systemui", "com.google.android.gms", "com.android.vending", "com.android.providers.downloads")) {
            assertTrue(
                pkg,
                FirewallPolicy.isAllowed(
                    FirewallMode.WHITELIST,
                    NetworkType.WIFI,
                    rule(packageName = pkg, whitelistAllowed = false, allowWifi = false),
                    isForeground = false,
                ),
            )
        }
    }

    @Test
    fun hasActiveBlockingIgnoresHarmlessAndExemptRules() {
        assertFalse(FirewallPolicy.hasActiveBlocking(emptyList()))
        // Defaults of a freshly created rule do not block anything.
        assertFalse(FirewallPolicy.hasActiveBlocking(listOf(rule())))
        // Exempt system packages never count, even when fully blocked.
        assertFalse(
            FirewallPolicy.hasActiveBlocking(
                listOf(
                    rule(packageName = "com.google.android.gms", allowWifi = false, allowMobile = false, blockBackground = true),
                    rule(packageName = "com.android.systemui", allowWifi = false),
                ),
            ),
        )
        // Any real network block or background block on either network counts.
        assertTrue(FirewallPolicy.hasActiveBlocking(listOf(rule(allowWifi = false))))
        assertTrue(FirewallPolicy.hasActiveBlocking(listOf(rule(allowMobile = false))))
        assertTrue(FirewallPolicy.hasActiveBlocking(listOf(rule(blockBackground = true))))
    }
}
