package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.FirewallAppInfo
import com.netpilot.app.domain.model.FirewallRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FirewallEntryMergerTest {

    private val installed = listOf(
        FirewallAppInfo("com.zeta.app", 10_001, "Zeta", isSystemApp = false),
        FirewallAppInfo("com.alpha.app", 10_002, "Alpha", isSystemApp = false),
        FirewallAppInfo("com.android.settings", 10_003, "Settings", isSystemApp = true),
    )

    private val seededRules = FirewallPolicy.DEFAULT_EXEMPT_PACKAGES.map { pkg ->
        FirewallRule(
            packageName = pkg,
            uid = 0,
            whitelistAllowed = true,
            isSystemApp = true,
        )
    }

    @Test
    fun mergesInstalledAppsWithRulesAndKeepsSeededExceptions() {
        val saved = seededRules + FirewallRule(
            packageName = "com.alpha.app",
            uid = 999,
            allowWifi = false,
            blockBackground = true,
        )
        val entries = FirewallEntryMerger.merge(installed, saved)

        // 3 installed apps + 4 seeded exceptions that are not installed in this test.
        assertEquals(7, entries.size)

        val alpha = entries.first { it.packageName == "com.alpha.app" }
        assertTrue(alpha.hasExplicitRule)
        assertFalse(alpha.rule.allowWifi)
        assertTrue(alpha.rule.blockBackground)
        // UID/system flag come from the real installed app info.
        assertEquals(10_002, alpha.uid)
        assertEquals(10_002, alpha.rule.uid)

        val beta = entries.first { it.packageName == "com.zeta.app" }
        assertFalse(beta.hasExplicitRule)
        assertTrue(beta.rule.allowWifi)
        assertTrue(beta.rule.allowMobile)
        assertFalse(beta.rule.whitelistAllowed)
        assertEquals(10_001, beta.uid)

        for (pkg in FirewallPolicy.DEFAULT_EXEMPT_PACKAGES) {
            val entry = entries.first { it.packageName == pkg }
            assertTrue(entry.isSystemApp)
            assertTrue(entry.hasExplicitRule)
            assertTrue(entry.rule.whitelistAllowed)
            assertEquals(FirewallEntryMerger.DEFAULT_SYSTEM_LABEL, entry.label)
        }

        // User apps come first alphabetically, then system apps alphabetically.
        assertEquals("Alpha", entries[0].label)
        assertEquals("Zeta", entries[1].label)
        assertEquals("Settings", entries[2].label)
        assertTrue(entries.drop(2).all { it.isSystemApp })
    }

    @Test
    fun skipsSavedRulesForUninstalledNonExemptPackages() {
        val saved = listOf(
            FirewallRule(packageName = "com.removed.app", uid = 10_500, allowWifi = false),
        )
        val entries = FirewallEntryMerger.merge(installed, saved)
        assertEquals(3, entries.size)
        assertTrue(entries.none { it.packageName == "com.removed.app" })
    }

    @Test
    fun installedExemptPackageIsNotDuplicated() {
        val installedWithGms = installed + FirewallAppInfo(
            packageName = "com.google.android.gms",
            uid = 10_020,
            label = "Google Play services",
            isSystemApp = true,
        )
        val entries = FirewallEntryMerger.merge(installedWithGms, seededRules)
        assertEquals(1, entries.count { it.packageName == "com.google.android.gms" })
        val gms = entries.first { it.packageName == "com.google.android.gms" }
        assertEquals("Google Play services", gms.label)
        assertEquals(10_020, gms.uid)
    }

    @Test
    fun duplicateSavedRulesForUninstalledExemptPackageEmitOnlyOnce() {
        val dupSaved = listOf(
            FirewallRule(packageName = "com.google.android.gms", uid = 10_020, whitelistAllowed = true),
            FirewallRule(packageName = "com.google.android.gms", uid = 10_021, whitelistAllowed = true),
        )
        val entries = FirewallEntryMerger.merge(installed, dupSaved)
        assertEquals(1, entries.count { it.packageName == "com.google.android.gms" })
        assertEquals(10_021, entries.first { it.packageName == "com.google.android.gms" }.uid)
    }
}
