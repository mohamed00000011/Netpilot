package com.netpilot.app.service.vpn

import com.netpilot.app.domain.model.FirewallAppInfo
import com.netpilot.app.domain.model.FirewallMode
import com.netpilot.app.domain.model.FirewallRule
import com.netpilot.app.domain.model.NetworkType
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DisallowedPackagesSelectorTest {

    private val self = "com.netpilot.app"
    private val apps = listOf(
        FirewallAppInfo("com.example.allowed", 10_010, "Allowed", false),
        FirewallAppInfo("com.example.blocked", 10_011, "Blocked", false),
        FirewallAppInfo("com.example.bg", 10_012, "Background", false),
        FirewallAppInfo("com.google.android.gms", 10_013, "GMS", true),
        FirewallAppInfo(self, 10_099, "Netpilot", false),
    )

    private val rules = listOf(
        FirewallRule(
            packageName = "com.example.blocked",
            uid = 10_011,
            allowWifi = false,
            allowMobile = true,
        ),
        FirewallRule(
            packageName = "com.example.bg",
            uid = 10_012,
            blockBackground = true,
        ),
        FirewallRule(
            packageName = "com.google.android.gms",
            uid = 10_013,
            whitelistAllowed = true,
            isSystemApp = true,
        ),
    )

    @Test
    fun shaperModeOnlyDisallowsSelf() {
        val result = DisallowedPackagesSelector.select(
            installedApps = apps,
            rules = rules,
            mode = FirewallMode.BLACKLIST,
            networkType = NetworkType.WIFI,
            speedLimitEnabled = true,
            selfPackage = self,
        )
        assertTrue(result == setOf(self))
    }

    @Test
    fun speedLimitOffLetsAllowedAppsBypassTunnel() {
        val result = DisallowedPackagesSelector.select(
            installedApps = apps,
            rules = rules,
            mode = FirewallMode.BLACKLIST,
            networkType = NetworkType.WIFI,
            speedLimitEnabled = false,
            selfPackage = self,
        )
        assertTrue(self in result)
        assertTrue("com.example.allowed" in result)
        assertFalse("com.example.blocked" in result)
        assertFalse("com.example.bg" in result)
    }

    @Test
    fun blacklistDisallowsAllowedAppsOnly() {
        val result = DisallowedPackagesSelector.select(
            installedApps = apps,
            rules = rules,
            mode = FirewallMode.BLACKLIST,
            networkType = NetworkType.WIFI,
            speedLimitEnabled = false,
            selfPackage = self,
        )
        assertTrue(self in result)
        assertTrue("com.example.allowed" in result)
        assertTrue("com.google.android.gms" in result)
        assertFalse("com.example.blocked" in result)
        assertFalse("com.example.bg" in result)
    }

    @Test
    fun networkSwitchChangesDisallowedList() {
        val wifi = DisallowedPackagesSelector.select(
            installedApps = apps,
            rules = rules,
            mode = FirewallMode.BLACKLIST,
            networkType = NetworkType.WIFI,
            speedLimitEnabled = false,
            selfPackage = self,
        )
        val mobile = DisallowedPackagesSelector.select(
            installedApps = apps,
            rules = rules,
            mode = FirewallMode.BLACKLIST,
            networkType = NetworkType.MOBILE,
            speedLimitEnabled = false,
            selfPackage = self,
        )
        assertFalse("com.example.blocked" in wifi)
        assertTrue("com.example.blocked" in mobile)
    }

    @Test
    fun whitelistDisallowsOnlyExplicitlyAllowedApps() {
        val result = DisallowedPackagesSelector.select(
            installedApps = apps,
            rules = rules,
            mode = FirewallMode.WHITELIST,
            networkType = NetworkType.WIFI,
            speedLimitEnabled = false,
            selfPackage = self,
        )
        assertTrue("com.google.android.gms" in result)
        assertFalse("com.example.allowed" in result)
        assertFalse("com.example.blocked" in result)
        assertFalse("com.example.bg" in result)
    }

    @Test
    fun whitelistBypassesTunnelForSharedUidWithDefaultExemptPackage() {
        val google = listOf(
            FirewallAppInfo("com.google.android.gms", 10_050, "GMS", true),
            FirewallAppInfo("com.google.android.gsf", 10_050, "GSF", true),
        )
        val result = DisallowedPackagesSelector.select(
            installedApps = google,
            rules = emptyList(),
            mode = FirewallMode.WHITELIST,
            networkType = NetworkType.WIFI,
            speedLimitEnabled = false,
            selfPackage = self,
        )
        assertTrue("com.google.android.gms" in result)
        assertTrue("com.google.android.gsf" in result)
    }

    @Test
    fun sharedUidNeedsAllPackagesAllowedToBypassTunnel() {
        val shared = listOf(
            FirewallAppInfo("com.shared.a", 10_300, "A", false),
            FirewallAppInfo("com.shared.b", 10_300, "B", false),
        )
        val blockedOne = listOf(
            FirewallRule(packageName = "com.shared.b", uid = 10_300, allowWifi = false),
        )
        val result = DisallowedPackagesSelector.select(
            installedApps = shared,
            rules = blockedOne,
            mode = FirewallMode.BLACKLIST,
            networkType = NetworkType.WIFI,
            speedLimitEnabled = false,
            selfPackage = self,
        )
        assertFalse("com.shared.a" in result)
        assertFalse("com.shared.b" in result)

        val allAllowed = DisallowedPackagesSelector.select(
            installedApps = shared,
            rules = emptyList(),
            mode = FirewallMode.BLACKLIST,
            networkType = NetworkType.WIFI,
            speedLimitEnabled = false,
            selfPackage = self,
        )
        assertTrue("com.shared.a" in allAllowed)
        assertTrue("com.shared.b" in allAllowed)
    }
}
