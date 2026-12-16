package com.netpilot.app.service.vpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TokenBucketTrafficShaperTest {

    private var nowNs: Long = 0L

    private fun shaper(
        downloadKbps: Int,
        uploadKbps: Int,
        enabled: Boolean = true,
    ) = TokenBucketTrafficShaper(
        downloadKbps = downloadKbps,
        uploadKbps = uploadKbps,
        enabled = enabled,
        timeProvider = { nowNs },
    )

    @Test
    fun disabledShaperAllowsEverything() {
        val shaper = shaper(downloadKbps = 64, uploadKbps = 64, enabled = false)
        repeat(10) {
            assertTrue(shaper.consumeDownload("flow", 100_000))
            assertTrue(shaper.consumeUpload("flow", 100_000))
        }
        assertEquals(0L, shaper.nextWakeupDelayMs())
    }

    @Test
    fun downloadAndUploadAreLimitedIndependently() {
        val shaper = shaper(downloadKbps = 64, uploadKbps = 1000)

        // Download: 64 Kbps = 8000 B/s; burst capacity 8000 bytes.
        assertTrue(shaper.consumeDownload("flow", 8000))
        assertFalse(shaper.consumeDownload("flow", 1000))

        // Upload still has its own untouched 125,000 B/s bucket.
        assertTrue(shaper.consumeUpload("flow", 100_000))
        assertFalse(shaper.consumeUpload("flow", 30_000))

        // After 100 ms, download refills 800 B and upload refills 12,500 B.
        nowNs += 100_000_000L
        assertTrue(shaper.consumeDownload("flow", 800))
        assertFalse(shaper.consumeDownload("flow", 1))
        // Upload had 25,000 left + 12,500 refilled = 37,500 tokens.
        assertTrue(shaper.consumeUpload("flow", 37_500))
        assertFalse(shaper.consumeUpload("flow", 1))
    }

    @Test
    fun zeroLimitMeansUnlimitedForThatDirection() {
        val shaper = shaper(downloadKbps = 0, uploadKbps = 0)
        repeat(5) {
            assertTrue(shaper.consumeDownload("flow", 1_000_000))
            assertTrue(shaper.consumeUpload("flow", 1_000_000))
        }
        assertEquals(0L, shaper.nextWakeupDelayMs())

        val downloadOnly = shaper(downloadKbps = 64, uploadKbps = 0)
        assertTrue(downloadOnly.consumeUpload("flow", 1_000_000))
        assertTrue(downloadOnly.consumeDownload("flow", 8000))
        assertFalse(downloadOnly.consumeDownload("flow", 100))
    }

    @Test
    fun nextWakeupReflectsRefillTimeAndClearsAfterConsume() {
        val shaper = shaper(downloadKbps = 64, uploadKbps = 64)
        assertTrue(shaper.consumeDownload("flow", 8000))
        assertFalse(shaper.consumeDownload("flow", 8000))
        assertEquals(1000L, shaper.nextWakeupDelayMs())

        nowNs += 400_000_000L // 400 ms -> 3200 tokens available
        assertFalse(shaper.consumeDownload("flow", 8000))
        assertEquals(600L, shaper.nextWakeupDelayMs())

        nowNs += 600_000_000L
        assertTrue(shaper.consumeDownload("flow", 8000))
        assertEquals(0L, shaper.nextWakeupDelayMs())
    }

    @Test
    fun throttleFlagsTrackEachDirectionUntilConsumed() {
        val shaper = shaper(downloadKbps = 64, uploadKbps = 64)
        assertFalse(shaper.isDownloadThrottled())
        assertFalse(shaper.isUploadThrottled())

        assertTrue(shaper.consumeDownload("flow", 8000))
        assertFalse(shaper.consumeDownload("flow", 8000))
        assertTrue(shaper.isDownloadThrottled())
        assertFalse(shaper.isUploadThrottled())

        assertTrue(shaper.consumeUpload("flow", 8000))
        assertFalse(shaper.consumeUpload("flow", 8000))
        assertTrue(shaper.isUploadThrottled())

        nowNs += 1_000_000_000L
        assertTrue(shaper.consumeDownload("flow", 8000))
        assertFalse(shaper.isDownloadThrottled())
        assertTrue(shaper.isUploadThrottled())
        assertTrue(shaper.consumeUpload("flow", 8000))
        assertFalse(shaper.isUploadThrottled())
    }

    @Test
    fun updateRatesAppliesImmediatelyWithoutReconnecting() {
        val shaper = shaper(downloadKbps = 64, uploadKbps = 1000)
        assertTrue(shaper.consumeDownload("flow", 8000))
        assertFalse(shaper.consumeDownload("flow", 1000))
        assertTrue(shaper.nextWakeupDelayMs() > 0L)

        // Raise the download limit live: 1 Mbps = 125,000 B/s.
        shaper.updateRates(downloadKbps = 1000, uploadKbps = 1000, nowNanos = nowNs)
        assertEquals(1000, shaper.currentDownloadKbps())
        assertEquals(1000, shaper.currentUploadKbps())
        assertEquals(0L, shaper.nextWakeupDelayMs())

        nowNs += 1_000_000_000L
        assertTrue(shaper.consumeDownload("flow", 125_000))
        assertFalse(shaper.consumeDownload("flow", 1000))

        // Switching a direction to 0 removes the limit immediately.
        shaper.updateRates(downloadKbps = 0, uploadKbps = 0, nowNanos = nowNs)
        assertTrue(shaper.consumeDownload("flow", 1_000_000))
        assertTrue(shaper.consumeUpload("flow", 1_000_000))
    }

    @Test
    fun enableAndDisableToggleBackpressure() {
        val shaper = shaper(downloadKbps = 64, uploadKbps = 64)
        assertTrue(shaper.consumeDownload("flow", 8000))
        assertFalse(shaper.consumeDownload("flow", 1000))

        shaper.setEnabled(false)
        assertTrue(shaper.consumeDownload("flow", 100_000))
        assertEquals(0L, shaper.nextWakeupDelayMs())

        shaper.setEnabled(true)
        // Bucket still has no tokens at the same instant.
        assertFalse(shaper.consumeDownload("flow", 1000))
    }

    @Test
    fun backpressureHelpersShrinkBuffersAndWindow() {
        val limited = shaper(downloadKbps = 64, uploadKbps = 64)
        assertEquals(8000, limited.maxTransferChunkBytes(16_384))
        assertEquals(8000, limited.downloadBufferBytes(256 * 1024))
        assertEquals(16_384, limited.advertisedReceiveWindowBytes(256 * 1024))
        assertEquals(16_384, limited.maxUploadQueueBytes(256 * 1024))

        val fast = shaper(downloadKbps = 10_000, uploadKbps = 10_000)
        assertEquals(16_384, fast.maxTransferChunkBytes(16_384))
        assertEquals(256 * 1024, fast.downloadBufferBytes(256 * 1024))
        assertEquals(256 * 1024, fast.advertisedReceiveWindowBytes(256 * 1024))

        val unlimited = shaper(downloadKbps = 0, uploadKbps = 0)
        assertEquals(16_384, unlimited.maxTransferChunkBytes(16_384))
        assertEquals(256 * 1024, unlimited.downloadBufferBytes(256 * 1024))
        assertEquals(256 * 1024, unlimited.advertisedReceiveWindowBytes(256 * 1024))

        limited.setEnabled(false)
        assertEquals(16_384, limited.maxTransferChunkBytes(16_384))
        assertEquals(256 * 1024, limited.downloadBufferBytes(256 * 1024))
        assertEquals(256 * 1024, limited.advertisedReceiveWindowBytes(256 * 1024))
    }

    @Test
    fun ratesAreClampedToDocumentedRange() {
        val shaper = shaper(downloadKbps = 1, uploadKbps = 50_000)
        assertEquals(64, shaper.currentDownloadKbps())
        assertEquals(20_000, shaper.currentUploadKbps())
    }
}
