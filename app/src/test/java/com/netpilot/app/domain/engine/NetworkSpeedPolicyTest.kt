package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.NetworkSpeedRule
import com.netpilot.app.domain.model.NetworkType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkSpeedPolicyTest {

    @Test
    fun buildNetworkKeyRejectsMissingOrUnknownIdentifiers() {
        assertNull(NetworkSpeedPolicy.buildNetworkKey(null, "HomeWifi"))
        assertNull(NetworkSpeedPolicy.buildNetworkKey(NetworkType.WIFI, ""))
        assertNull(NetworkSpeedPolicy.buildNetworkKey(NetworkType.WIFI, "   "))
        assertNull(NetworkSpeedPolicy.buildNetworkKey(NetworkType.WIFI, "<unknown ssid>"))
        assertNull(NetworkSpeedPolicy.buildNetworkKey(NetworkType.WIFI, "\"<unknown ssid>\""))
        assertNull(NetworkSpeedPolicy.buildNetworkKey(NetworkType.WIFI, "\"\""))
        assertNull(NetworkSpeedPolicy.buildNetworkKey(NetworkType.WIFI, "0x"))

        assertEquals("WIFI:HomeWifi", NetworkSpeedPolicy.buildNetworkKey(NetworkType.WIFI, " HomeWifi "))
        assertEquals("MOBILE:SUB_2", NetworkSpeedPolicy.buildNetworkKey(NetworkType.MOBILE, "SUB_2"))
    }

    @Test
    fun sanitizeLimitKeepsZeroUnlimitedAndClampsPositiveRates() {
        assertEquals(0, NetworkSpeedPolicy.sanitizeLimitKbps(0))
        assertEquals(0, NetworkSpeedPolicy.sanitizeLimitKbps(-10))
        assertEquals(64, NetworkSpeedPolicy.sanitizeLimitKbps(1))
        assertEquals(512, NetworkSpeedPolicy.sanitizeLimitKbps(512))
        assertEquals(20_000, NetworkSpeedPolicy.sanitizeLimitKbps(50_000))
    }

    @Test
    fun appliesSavedRuleWhenConfiguredByUser() {
        val rule = NetworkSpeedRule(
            networkKey = "WIFI:Office",
            displayName = "Office",
            networkType = NetworkType.WIFI,
            speedLimitEnabled = true,
            downloadLimitKbps = 2000,
            uploadLimitKbps = 1000,
            configuredByUser = true,
            updatedAt = 1000L,
        )

        val decision = NetworkSpeedPolicy.evaluateNetworkChange(
            networkKey = "WIFI:Office",
            existingRule = rule,
            alreadyAlertedKeys = emptySet(),
        )

        assertTrue(decision is NetworkSpeedDecision.ApplyRule)
        assertEquals(rule, (decision as NetworkSpeedDecision.ApplyRule).rule)
    }

    @Test
    fun notifiesOnceForNewNetworkAndIgnoresInvalidKey() {
        val ignored = NetworkSpeedPolicy.evaluateNetworkChange(
            networkKey = null,
            existingRule = null,
            alreadyAlertedKeys = emptySet(),
        )
        assertEquals(NetworkSpeedDecision.Ignore, ignored)

        val firstNotify = NetworkSpeedPolicy.evaluateNetworkChange(
            networkKey = "WIFI:Cafe",
            existingRule = null,
            alreadyAlertedKeys = emptySet(),
        )
        assertEquals(NetworkSpeedDecision.NotifyNewNetwork("WIFI:Cafe"), firstNotify)

        val secondCheck = NetworkSpeedPolicy.evaluateNetworkChange(
            networkKey = "WIFI:Cafe",
            existingRule = null,
            alreadyAlertedKeys = setOf("WIFI:Cafe"),
        )
        assertEquals(NetworkSpeedDecision.NoAction, secondCheck)
    }
}
