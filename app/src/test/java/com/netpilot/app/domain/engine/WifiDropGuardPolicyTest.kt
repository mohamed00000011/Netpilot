package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.NetworkType
import org.junit.Assert.assertEquals
import org.junit.Test

class WifiDropGuardPolicyTest {

    @Test
    fun `wifi to mobile while vpn active and guard enabled activates 64 kbps`() {
        val decision = WifiDropGuardPolicy.evaluate(
            previousType = NetworkType.WIFI,
            currentType = NetworkType.MOBILE,
            guardEnabled = true,
            vpnActive = true,
        )
        assertEquals(WifiDropGuardDecision.ActivateGuard(64), decision)
    }

    @Test
    fun `wifi to mobile when guard disabled returns NoAction`() {
        val decision = WifiDropGuardPolicy.evaluate(
            previousType = NetworkType.WIFI,
            currentType = NetworkType.MOBILE,
            guardEnabled = false,
            vpnActive = true,
        )
        assertEquals(WifiDropGuardDecision.NoAction, decision)
    }

    @Test
    fun `wifi to mobile when vpn inactive returns NoAction`() {
        val decision = WifiDropGuardPolicy.evaluate(
            previousType = NetworkType.WIFI,
            currentType = NetworkType.MOBILE,
            guardEnabled = true,
            vpnActive = false,
        )
        assertEquals(WifiDropGuardDecision.NoAction, decision)
    }

    @Test
    fun `mobile to wifi or same network returns NoAction`() {
        assertEquals(
            WifiDropGuardDecision.NoAction,
            WifiDropGuardPolicy.evaluate(NetworkType.MOBILE, NetworkType.WIFI, guardEnabled = true, vpnActive = true),
        )
        assertEquals(
            WifiDropGuardDecision.NoAction,
            WifiDropGuardPolicy.evaluate(NetworkType.MOBILE, NetworkType.MOBILE, guardEnabled = true, vpnActive = true),
        )
        assertEquals(
            WifiDropGuardDecision.NoAction,
            WifiDropGuardPolicy.evaluate(null, NetworkType.MOBILE, guardEnabled = true, vpnActive = true),
        )
    }
}
