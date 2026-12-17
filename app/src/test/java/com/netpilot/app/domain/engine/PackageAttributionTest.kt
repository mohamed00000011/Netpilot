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
    fun wifiPackagesLinkedToDifferentSsidsNeverOverlap() {
        val home = pkg(NetworkType.WIFI, identifier = "HomeWiFi")
        val office = pkg(NetworkType.WIFI, identifier = "OfficeWiFi")
        val allWifi = pkg(NetworkType.WIFI, identifier = null)
        val record = record(NetworkType.WIFI, "HomeWiFi")

        assertTrue(PackageAttribution.matches(home, record))
        assertFalse(PackageAttribution.matches(office, record))
        assertFalse(PackageAttribution.matches(home, record.copy(networkIdentifier = "")))
        assertFalse(PackageAttribution.matches(office, record.copy(networkIdentifier = "")))
        assertTrue(PackageAttribution.matches(allWifi, record))
        assertTrue(PackageAttribution.matches(allWifi, record.copy(networkIdentifier = "")))
    }

    @Test
    fun sumBytesCountsOnlyRecordsMatchingTheLinkedWifiNetwork() {
        val bucketMs = UsageAggregator.DEFAULT_BUCKET_MS
        val home = pkg(NetworkType.WIFI, identifier = "HomeWiFi")
        val records = listOf(
            record(NetworkType.WIFI, "HomeWiFi", bucketStart = 1L * bucketMs, rx = 1000, tx = 100),
            record(NetworkType.WIFI, "OfficeWiFi", bucketStart = 1L * bucketMs, rx = 5000, tx = 500),
            record(NetworkType.WIFI, "", bucketStart = 1L * bucketMs, rx = 4000, tx = 400),
            record(NetworkType.WIFI, "HomeWiFi", bucketStart = 2L * bucketMs, rx = 800, tx = 80),
        )
        val total = PackageAttribution.sumBytes(
            pkg = home,
            records = records,
            cycleStartMs = 0L,
            nowMs = 4L * bucketMs,
        )
        assertEquals(1980L, total)
    }

    @Test
    fun sumBytesRespectsCycleWindowAndReset() {
        val bucketMs = UsageAggregator.DEFAULT_BUCKET_MS
        val mobile = pkg(NetworkType.MOBILE, cycleResetAt = 2L * bucketMs + 500L)
        val records = listOf(
            record(NetworkType.MOBILE, bucketStart = 1L * bucketMs, rx = 100, tx = 0), // before reset bucket
            record(NetworkType.MOBILE, bucketStart = 2L * bucketMs, rx = 200, tx = 20), // counted
            record(NetworkType.MOBILE, bucketStart = 3L * bucketMs, rx = 300, tx = 30), // counted
            record(NetworkType.WIFI, bucketStart = 3L * bucketMs, rx = 999, tx = 0), // wrong type
        )
        val total = PackageAttribution.sumBytes(
            pkg = mobile,
            records = records,
            cycleStartMs = 0L,
            nowMs = 5L * bucketMs,
        )
        assertEquals(550L, total)
    }

    @Test
    fun bucketStraddlingCycleStartIsWeightedByTheShareInsideTheCycle() {
        val bucketMs = UsageAggregator.DEFAULT_BUCKET_MS
        // Cycle starts mid-bucket (e.g. local midnight at 21:00 UTC inside 20:00-22:00).
        val cycleStart = 5L * bucketMs + bucketMs / 2
        val wifi = pkg(NetworkType.WIFI, createdAt = 0L, cycleStartDay = 1)
        val records = listOf(
            record(NetworkType.WIFI, bucketStart = 4L * bucketMs, rx = 999, tx = 0), // before cycle
            record(NetworkType.WIFI, bucketStart = 5L * bucketMs, rx = 800, tx = 0), // half inside
            record(NetworkType.WIFI, bucketStart = 6L * bucketMs, rx = 300, tx = 100), // inside
        )
        val total = PackageAttribution.sumBytes(
            pkg = wifi,
            records = records,
            cycleStartMs = cycleStart,
            nowMs = 8L * bucketMs,
        )
        assertEquals(400L + 400L, total)
    }

    @Test
    fun bucketStraddlingManualResetIsWeightedFromTheResetMoment() {
        val bucketMs = UsageAggregator.DEFAULT_BUCKET_MS
        val wifi = pkg(NetworkType.WIFI, createdAt = 0L)
        val records = listOf(
            record(NetworkType.WIFI, bucketStart = 1L * bucketMs, rx = 500, tx = 0),
            record(NetworkType.WIFI, bucketStart = 2L * bucketMs, rx = 200, tx = 50),
        )
        // Reset halfway through the 2-hour bucket: only the half after the reset counts,
        // so the counter restarts near zero instead of jumping back to the old value.
        val total = PackageAttribution.sumBytes(
            pkg = wifi,
            records = records,
            cycleStartMs = 0L,
            nowMs = 4L * bucketMs,
            cycleResetAt = 2L * bucketMs + bucketMs / 2,
        )
        assertEquals(125L, total)
    }

    @Test
    fun midBucketCreationCountsCurrentTwoHourBucket() {
        val bucketMs = UsageAggregator.DEFAULT_BUCKET_MS
        val bucket14 = 10L * bucketMs
        val createdAt1440 = bucket14 + 40L * 60L * 1000L
        val wifi = pkg(NetworkType.WIFI, createdAt = createdAt1440)
        val records = listOf(
            record(NetworkType.WIFI, bucketStart = bucket14 - bucketMs, rx = 500, tx = 0),
            record(NetworkType.WIFI, bucketStart = bucket14, rx = 2000, tx = 500),
        )
        val total = PackageAttribution.sumBytes(
            pkg = wifi,
            records = records,
            cycleStartMs = bucket14 - 5L * bucketMs,
            nowMs = createdAt1440 + 60_000L,
        )
        assertEquals(2500L, total)
    }

    @Test
    fun sumBytesIgnoresDeviceWideAggregateRow() {
        val bucketMs = UsageAggregator.DEFAULT_BUCKET_MS
        val wifi = pkg(NetworkType.WIFI, createdAt = 0L)
        val appRow = record(NetworkType.WIFI, bucketStart = bucketMs, rx = 1000, tx = 100)
        val aggregateRow = appRow.copy(
            uid = UsageSampleReconciler.UID_ALL,
            packageName = "uid:-1",
            rxForegroundBytes = 9000,
            txForegroundBytes = 900,
        )
        val total = PackageAttribution.sumBytes(
            pkg = wifi,
            records = listOf(appRow, aggregateRow),
            cycleStartMs = 0L,
            nowMs = 3L * bucketMs,
        )
        assertEquals(1100L, total)
    }

    @Test
    fun sumBytesReturnsZeroWhenNowIsAtOrBeforeEffectiveStart() {
        val bucketMs = UsageAggregator.DEFAULT_BUCKET_MS
        val wifi = pkg(NetworkType.WIFI, createdAt = 2L * bucketMs)
        val records = listOf(record(NetworkType.WIFI, bucketStart = 2L * bucketMs, rx = 1000, tx = 500))
        assertEquals(0L, PackageAttribution.sumBytes(wifi, records, cycleStartMs = 0L, nowMs = 2L * bucketMs))
        assertEquals(0L, PackageAttribution.sumBytes(wifi, records, cycleStartMs = 0L, nowMs = 1L * bucketMs))
    }

    @Test
    fun sumBytesWeightsBucketStraddlingBothEffectiveStartAndNow() {
        val bucketMs = UsageAggregator.DEFAULT_BUCKET_MS
        val cycleStart = 5L * bucketMs + bucketMs / 4 // 25% into bucket
        val nowMs = 5L * bucketMs + (3 * bucketMs) / 4 // 75% into bucket -> 50% / 75% of observed data
        val wifi = pkg(NetworkType.WIFI, createdAt = 0L)
        val records = listOf(
            record(NetworkType.WIFI, bucketStart = 5L * bucketMs, rx = 1000, tx = 0),
        )
        val total = PackageAttribution.sumBytes(wifi, records, cycleStartMs = cycleStart, nowMs = nowMs)
        assertEquals(667L, total)

        // Once the bucket has completed (nowMs >= bucketEnd), 75% of the full bucket is 750L.
        val completedTotal = PackageAttribution.sumBytes(
            wifi,
            records,
            cycleStartMs = cycleStart,
            nowMs = 6L * bucketMs,
        )
        assertEquals(750L, completedTotal)
    }
}
