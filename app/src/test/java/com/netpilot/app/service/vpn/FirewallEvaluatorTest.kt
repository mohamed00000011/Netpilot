package com.netpilot.app.service.vpn

import com.netpilot.app.domain.model.FirewallMode
import com.netpilot.app.domain.model.FirewallRule
import com.netpilot.app.domain.model.NetworkType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
    fun blockedAttemptResolvesRealBlockedPackageAndNetwork() {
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
        val attempt = eval.blockedAttempt(10123, 100L)
        assertEquals(BlockedAttempt(10123, "com.example.app", NetworkType.MOBILE), attempt)
    }

    @Test
    fun blockedAttemptIgnoresSystemAndUnknownUids() {
        val snapshot = FirewallSnapshot(
            mode = FirewallMode.WHITELIST,
            networkType = NetworkType.WIFI,
        )
        val eval = evaluator(snapshot, emptyMap())
        assertNull(eval.blockedAttempt(-1, 0L))
        assertNull(eval.blockedAttempt(0, 0L))
        assertNull(eval.blockedAttempt(1000, 0L))
        assertNull(eval.blockedAttempt(1051, 0L))
        assertNull(eval.blockedAttempt(10123, 0L)) // no packages resolved
    }

    @Test
    fun blockedAttemptIsNullForAllowedApp() {
        val snapshot = FirewallSnapshot(
            mode = FirewallMode.BLACKLIST,
            networkType = NetworkType.WIFI,
            rulesByPackage = mapOf(
                "com.example.app" to FirewallRule(
                    packageName = "com.example.app",
                    uid = 10123,
                    allowWifi = true,
                ),
            ),
        )
        val eval = evaluator(snapshot, mapOf(10123 to listOf("com.example.app")))
        assertNull(eval.blockedAttempt(10123, 0L))
    }

    @Test
    fun blockedAttemptDetectsBackgroundBlockWhenNotForeground() {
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
        val eval = evaluator(snapshot, mapOf(10123 to listOf("com.example.app")), foreground = false)
        assertEquals(
            BlockedAttempt(10123, "com.example.app", NetworkType.WIFI),
            eval.blockedAttempt(10123, 0L),
        )
    }
}
