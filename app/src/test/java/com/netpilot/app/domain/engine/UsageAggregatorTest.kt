package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.NetworkType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageAggregatorTest {

    private val twoHours = UsageAggregator.DEFAULT_BUCKET_MS

    private fun sample(
        uid: Int = 10100,
        packageName: String = "com.example.app",
        type: NetworkType = NetworkType.WIFI,
        identifier: String = "Home",
        timestamp: Long = 0L,
        background: Boolean = false,
        rx: Long = 0L,
        tx: Long = 0L,
    ) = UsageAggregator.RawUsageSample(
        uid = uid,
        packageName = packageName,
        networkType = type,
        networkIdentifier = identifier,
        timestampMs = timestamp,
        isBackground = background,
        rxBytes = rx,
        txBytes = tx,
    )

    @Test
    fun alignsTimestampsToFixedTwoHourBuckets() {
        assertEquals(0L, UsageAggregator.alignToBucket(0L))
        assertEquals(0L, UsageAggregator.alignToBucket(twoHours - 1))
        assertEquals(twoHours, UsageAggregator.alignToBucket(twoHours))
        assertEquals(twoHours * 3, UsageAggregator.alignToBucket(twoHours * 3 + 12345L))
    }

    @Test
    fun mergesForegroundAndBackgroundSamplesWithinSameBucket() {
        val records = UsageAggregator.aggregate(
            listOf(
                sample(timestamp = 1000L, background = false, rx = 1000, tx = 100),
                sample(timestamp = 2000L, background = false, rx = 500, tx = 50),
                sample(timestamp = 3000L, background = true, rx = 700, tx = 70),
            ),
        )
        assertEquals(1, records.size)
        val record = records.single()
        assertEquals(0L, record.bucketStart)
        assertEquals(1500L, record.rxForegroundBytes)
        assertEquals(150L, record.txForegroundBytes)
        assertEquals(700L, record.rxBackgroundBytes)
        assertEquals(70L, record.txBackgroundBytes)
    }

    @Test
    fun keepsDifferentBucketsNetworksAndPackagesSeparate() {
        val records = UsageAggregator.aggregate(
            listOf(
                sample(timestamp = 0L, rx = 100),
                sample(timestamp = twoHours, rx = 200),
                sample(timestamp = 0L, type = NetworkType.MOBILE, identifier = "SUB_1", rx = 300),
                sample(timestamp = 0L, packageName = "com.other.app", uid = 10200, rx = 400),
            ),
        )
        assertEquals(4, records.size)
        val total = records.sumOf { it.totalBytes }
        assertEquals(1000L, total)
    }

    @Test
    fun emptySamplesAreSkipped() {
        val records = UsageAggregator.aggregate(
            listOf(
                sample(rx = 0, tx = 0),
                sample(rx = 0, tx = 50),
            ),
        )
        assertEquals(1, records.size)
        assertEquals(50L, records.single().totalBytes)
    }

    @Test
    fun identifierStaysNonNullDefaultEmptyString() {
        val records = UsageAggregator.aggregate(listOf(sample(identifier = "", rx = 10)))
        assertEquals("", records.single().networkIdentifier)
    }

    @Test
    fun mergeByPackageSumsAllBucketsForPackage() {
        val records = UsageAggregator.aggregate(
            listOf(
                sample(timestamp = 0L, rx = 100, tx = 10),
                sample(timestamp = twoHours, rx = 200, tx = 20),
                sample(timestamp = 0L, packageName = "com.other.app", uid = 10200, rx = 50, tx = 5),
            ),
        )
        val merged = UsageAggregator.mergeByPackage(records)
        assertEquals(2, merged.size)
        val mergedApp = merged.first { it.packageName == "com.example.app" }
        assertEquals(300L, mergedApp.rxForegroundBytes)
        assertEquals(30L, mergedApp.txForegroundBytes)
        assertEquals(330L, mergedApp.totalBytes)
        assertTrue(merged.any { it.packageName == "com.other.app" && it.totalBytes == 55L })
    }
}
