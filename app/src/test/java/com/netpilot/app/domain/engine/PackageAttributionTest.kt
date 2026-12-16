package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.DataPackage
import com.netpilot.app.domain.model.NetworkType
import com.netpilot.app.domain.model.UsageSnapshotRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PackageAttributionTest {

    private fun record(
        type: NetworkType,
        identifier: String = "",
        bucketStart: Long = 0L,
        rx: Long = 1000,
        tx: Long = 100,
    ) = UsageSnapshotRecord(
        bucketStart = bucketStart,
        packageName = "com.example.app",
        uid = 10100,
        networkType = type,
        networkIdentifier = identifier,
        rxForegroundBytes = rx,
        txForegroundBytes = tx,
    )

    private fun pkg(
        type: NetworkType,
        identifier: String? = null,
        cycleStartDay: Int = 1,
        cycleResetAt: Long? = null,
        createdAt: Long = 0L,
    ) = DataPackage(
        id = 1L,
        name = "Package",
        networkType = type,
        networkIdentifier = identifier,
        limitBytes = 10_000_000L,
        cycleStartDay = cycleStartDay,
        cycleResetAt = cycleResetAt,
        createdAt = createdAt,
    )

    @Test
    fun packageWithoutIdentifierCoversAllNetworksOfItsType() {
        val mobile = pkg(NetworkType.MOBILE, identifier = null)
        assertTrue(PackageAttribution.matches(mobile, record(NetworkType.MOBILE, "SUB_1")))
        assertTrue(PackageAttribution.matches(mobile, record(NetworkType.MOBILE, "")))
        assertFalse(PackageAttribution.matches(mobile, record(NetworkType.WIFI, "Home")))
    }

    @Test
    fun packageWithIdentifierMatchesOnlyThatNetwork() {
        val wifi = pkg(NetworkType.WIFI, identifier = "Home")
        assertTrue(PackageAttribution.matches(wifi, record(NetworkType.WIFI, "Home")))
        assertFalse(PackageAttribution.matches(wifi, record(NetworkType.WIFI, "Office")))
        assertFalse(PackageAttribution.matches(wifi, record(NetworkType.WIFI, "")))
    }

    @Test
    fun sumBytesRespectsCycleWindowAndReset() {
        val mobile = pkg(NetworkType.MOBILE, cycleResetAt = 1500L)
        val records = listOf(
            record(NetworkType.MOBILE, bucketStart = 1000L, rx = 100, tx = 0), // before reset
            record(NetworkType.MOBILE, bucketStart = 2000L, rx = 200, tx = 20), // counted
            record(NetworkType.MOBILE, bucketStart = 3000L, rx = 300, tx = 30), // counted
            record(NetworkType.WIFI, bucketStart = 3000L, rx = 999, tx = 0), // wrong type
        )
        val total = PackageAttribution.sumBytes(
            pkg = mobile,
            records = records,
            cycleStartMs = 500L,
            nowMs = 5000L,
        )
        assertEquals(550L, total)
    }
}
