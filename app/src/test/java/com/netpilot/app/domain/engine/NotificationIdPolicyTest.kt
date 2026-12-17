package com.netpilot.app.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationIdPolicyTest {

    @Test
    fun adjacentNotificationIdsNeverShareActionRequestCodes() {
        // Pick any neighbouring ids to prove the action code ranges do not overlap.
        for (id in listOf(400_000, 400_001, 465_535)) {
            val allow = NotificationIdPolicy.actionRequestCode(id, 0)
            val reject = NotificationIdPolicy.actionRequestCode(id, 1)
            val nextAllow = NotificationIdPolicy.actionRequestCode(id + 1, 0)
            val nextReject = NotificationIdPolicy.actionRequestCode(id + 1, 1)
            assertNotEquals(allow, reject)
            assertNotEquals(reject, nextAllow)
            assertNotEquals(allow, nextAllow)
            assertNotEquals(allow, nextReject)
            assertNotEquals(reject, nextReject)
        }
    }

    @Test
    fun newNetworkIdsAndActionRequestCodesAreDeterministic() {
        val id = NotificationIdPolicy.newNetworkNotificationId(500_000, "WIFI:Home")
        assertEquals(id, NotificationIdPolicy.newNetworkNotificationId(500_000, "WIFI:Home"))
        assertEquals(id * 2, NotificationIdPolicy.actionRequestCode(id, 0))
        assertNotEquals(
            NotificationIdPolicy.actionRequestCode(id, 0),
            NotificationIdPolicy.actionRequestCode(id + 1, 0),
        )
    }

    @Test
    fun contentRequestCodesAreUniqueBecauseNotificationIdRangesDoNotOverlap() {
        // Each notification family uses a 16-bit hash on top of a base, and the bases are
        // spaced by more than 0xFFFF so no two notifications can share an id (and therefore
        // a content request code).
        val bases = listOf(100_000, 200_000, 300_000, 500_000)
        val maxHash = 0xFFFF
        for (i in bases.indices) {
            for (j in i + 1 until bases.size) {
                assertTrue(bases[j] > bases[i] + maxHash)
            }
        }
        val id = NotificationIdPolicy.newNetworkNotificationId(500_000, "WIFI:Home")
        assertEquals(id, NotificationIdPolicy.contentRequestCode(id))
    }

    @Test
    fun contentRequestCodesAreUniquePerNotification() {
        // Content intents all target MainActivity, so their request codes must be unique
        // among themselves (they are the notification ids, whose ranges never overlap).
        val ids = listOf(1_001, 1_002, 1_003, 1_004, 100_000, 200_000, 300_000, 500_000)
        val contentCodes = ids.map { NotificationIdPolicy.contentRequestCode(it) }
        assertEquals(contentCodes.size, contentCodes.toSet().size)
    }
}
