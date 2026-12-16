package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.AppCategory
import com.netpilot.app.domain.model.FirewallAppEntry
import com.netpilot.app.domain.model.FirewallMode
import com.netpilot.app.domain.model.FirewallRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FirewallCategoryBulkPolicyTest {

    private fun entry(
        pkg: String,
        uid: Int,
        category: AppCategory,
        allowWifi: Boolean = true,
        allowMobile: Boolean = true,
        whitelistAllowed: Boolean = false,
    ) = FirewallAppEntry(
        packageName = pkg,
        uid = uid,
        label = pkg,
        isSystemApp = false,
        rule = FirewallRule(
            packageName = pkg,
            uid = uid,
            allowWifi = allowWifi,
            allowMobile = allowMobile,
            whitelistAllowed = whitelistAllowed,
        ),
        hasExplicitRule = false,
        category = category,
    )

    @Test
    fun `filterByCategory returns all when null and filters when specified`() {
        val list = listOf(
            entry("com.social", 10001, AppCategory.SOCIAL),
            entry("com.game", 10002, AppCategory.GAMES),
        )
        assertEquals(2, FirewallCategoryBulkPolicy.filterByCategory(list, null).size)
        val games = FirewallCategoryBulkPolicy.filterByCategory(list, AppCategory.GAMES)
        assertEquals(1, games.size)
        assertEquals("com.game", games.first().packageName)
    }

    @Test
    fun `bulk block mobile skips exempt system packages and updates matching category`() {
        val list = listOf(
            entry("com.social.a", 10001, AppCategory.SOCIAL),
            entry("com.google.android.gms", 10002, AppCategory.SOCIAL),
            entry("com.game.a", 10003, AppCategory.GAMES),
        )
        val updated = FirewallCategoryBulkPolicy.buildBulkMobileRules(
            entries = list,
            category = AppCategory.SOCIAL,
            allowMobile = false,
            mode = FirewallMode.BLACKLIST,
            nowMs = 1234L,
        )
        assertEquals(1, updated.size)
        assertEquals("com.social.a", updated[0].packageName)
        assertFalse(updated[0].allowMobile)
        assertTrue(updated[0].allowWifi)
        assertEquals(1234L, updated[0].updatedAt)
    }

    @Test
    fun `bulk allow mobile in whitelist mode sets whitelistAllowed and allowMobile`() {
        val list = listOf(
            entry("com.media.a", 10010, AppCategory.MEDIA, allowWifi = true, allowMobile = false, whitelistAllowed = false),
        )
        val updated = FirewallCategoryBulkPolicy.buildBulkMobileRules(
            entries = list,
            category = AppCategory.MEDIA,
            allowMobile = true,
            mode = FirewallMode.WHITELIST,
            nowMs = 5000L,
        )
        assertEquals(1, updated.size)
        assertTrue(updated[0].whitelistAllowed)
        assertTrue(updated[0].allowMobile)
        assertFalse(updated[0].allowWifi)
    }

    @Test
    fun `bulk block mobile skips self package`() {
        val list = listOf(
            entry(FirewallPolicy.SELF_PACKAGE_NAME, 10999, AppCategory.OTHER),
            entry("com.other.app", 10011, AppCategory.OTHER),
        )
        val updated = FirewallCategoryBulkPolicy.buildBulkMobileRules(
            entries = list,
            category = AppCategory.OTHER,
            allowMobile = false,
            mode = FirewallMode.BLACKLIST,
            nowMs = 2000L,
        )
        assertEquals(listOf("com.other.app"), updated.map { it.packageName })
    }
}
