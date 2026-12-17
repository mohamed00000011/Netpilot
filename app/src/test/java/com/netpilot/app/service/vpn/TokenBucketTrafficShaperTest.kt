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
    fun throttleFlagsTrackEachDirectionAndExpire() {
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
        assertFalse(shaper.isDownloadThrottled())
        assertFalse(shaper.isUploadThrottled())
        assertTrue(shaper.consumeDownload("flow", 8000))
        assertTrue(shaper.consumeUpload("flow", 8000))
        assertFalse(shaper.isDownloadThrottled())
        assertFalse(shaper.isUploadThrottled())
    }

    @Test
    fun throttleFlagsAndWakeupResetAutomaticallyAfterDeadline() {
        val shaper = shaper(downloadKbps = 64, uploadKbps = 64)
        assertTrue(shaper.consumeDownload("flow", 8000))
        assertFalse(shaper.consumeDownload("flow", 8000))
        assertTrue(shaper.consumeUpload("flow", 8000))
        assertFalse(shaper.consumeUpload("flow", 8000))
        assertTrue(shaper.isDownloadThrottled())
        assertTrue(shaper.isUploadThrottled())
        assertTrue(shaper.nextWakeupDelayMs() > 0L)

        // Advance past the full refill deadline without consuming anything.
        nowNs += 1_000_000_000L
        assertFalse(shaper.isDownloadThrottled())
        assertFalse(shaper.isUploadThrottled())
        assertEquals(0L, shaper.nextWakeupDelayMs())
        // A new consumption still works after the automatic reset.
        assertTrue(shaper.consumeDownload("flow", 8000))
        assertTrue(shaper.consumeUpload("flow", 8000))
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
    fun raiseRateRefreshesTokensAndClearsWakeImmediately() {
        val shaper = shaper(downloadKbps = 64, uploadKbps = 64)
        assertTrue(shaper.consumeDownload("flow", 8000))
        assertFalse(shaper.consumeDownload("flow", 1000))
        assertTrue(shaper.isDownloadThrottled())
        assertTrue(shaper.nextWakeupDelayMs() > 0L)

        // Raise the download limit live to 1 Mbps = 125,000 B/s at the same instant.
        shaper.updateRates(downloadKbps = 1000, uploadKbps = 64, nowNanos = nowNs)
        assertFalse(shaper.isDownloadThrottled())
        assertEquals(0L, shaper.nextWakeupDelayMs())
        // The bucket was refreshed to the new capacity without waiting for refill.
        assertTrue(shaper.consumeDownload("flow", 125_000))
        assertFalse(shaper.consumeDownload("flow", 1))
    }

    @Test
    fun raiseUploadRateRefreshesUploadTokensAndClearsWake() {
        val shaper = shaper(downloadKbps = 64, uploadKbps = 64)
        assertTrue(shaper.consumeUpload("flow", 8000))
        assertFalse(shaper.consumeUpload("flow", 1000))
        assertTrue(shaper.isUploadThrottled())

        shaper.updateRates(downloadKbps = 64, uploadKbps = 1000, nowNanos = nowNs)
        assertFalse(shaper.isUploadThrottled())
        assertEquals(0L, shaper.nextWakeupDelayMs())
        assertTrue(shaper.consumeUpload("flow", 125_000))
        assertFalse(shaper.consumeUpload("flow", 1))
    }

    @Test
    fun unlimitedUpdateClearsWakeTimersAndRemovesDirectionLimit() {
        val shaper = shaper(downloadKbps = 64, uploadKbps = 64)
        assertTrue(shaper.consumeDownload("flow", 8000))
        assertFalse(shaper.consumeDownload("flow", 1000))
        assertTrue(shaper.isDownloadThrottled())

        shaper.updateRates(downloadKbps = 0, uploadKbps = 0, nowNanos = nowNs)
        assertFalse(shaper.isDownloadThrottled())
        assertFalse(shaper.isUploadThrottled())
        assertEquals(0L, shaper.nextWakeupDelayMs())
        assertTrue(shaper.consumeDownload("flow", 1_000_000))
    }

    @Test
    fun enableAndDisableToggleBackpressureAndRefreshesBuckets() {
        val shaper = shaper(downloadKbps = 64, uploadKbps = 64)
        assertTrue(shaper.consumeDownload("flow", 8000))
        assertFalse(shaper.consumeDownload("flow", 1000))
        assertTrue(shaper.consumeUpload("flow", 8000))
        assertFalse(shaper.consumeUpload("flow", 1000))
        assertTrue(shaper.isDownloadThrottled())
        assertTrue(shaper.isUploadThrottled())

        shaper.setEnabled(false)
        assertTrue(shaper.consumeDownload("flow", 100_000))
        assertTrue(shaper.consumeUpload("flow", 100_000))
        assertEquals(0L, shaper.nextWakeupDelayMs())
        assertFalse(shaper.isDownloadThrottled())
        assertFalse(shaper.isUploadThrottled())

        // Re-enabling starts from a refreshed bucket instead of the old empty balance.
        shaper.setEnabled(true)
        assertTrue(shaper.consumeDownload("flow", 8000))
        assertFalse(shaper.consumeDownload("flow", 1))
        assertTrue(shaper.consumeUpload("flow", 8000))
        assertFalse(shaper.consumeUpload("flow", 1))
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
    fun refundUploadReturnsTokensAndClearsUploadWake() {
        val shaper = shaper(downloadKbps = 64, uploadKbps = 64)
        assertTrue(shaper.consumeUpload("flow", 8000))
        assertFalse(shaper.consumeUpload("flow", 8000))
        assertTrue(shaper.isUploadThrottled())

        // The socket rejected the 8000 reserved bytes: everything goes back.
        shaper.refundUpload(8000)
        assertFalse(shaper.isUploadThrottled())
        assertEquals(0L, shaper.nextWakeupDelayMs())
        assertTrue(shaper.consumeUpload("flow", 8000))

        // A partial write refunds only the unsent part.
        assertTrue(shaper.consumeUpload("flow", 4000).not())
        nowNs += 1_000_000_000L
        assertTrue(shaper.consumeUpload("flow", 8000))
        shaper.refundUpload(3000)
        // Capacity is 8000, so the refund cannot create more than the burst size.
        assertFalse(shaper.consumeUpload("flow", 8001))
    }

    @Test
    fun refundDownloadRestoresTokensIndependentlyFromUpload() {
        val shaper = shaper(downloadKbps = 64, uploadKbps = 64)
        assertTrue(shaper.consumeDownload("flow", 8000))
        assertFalse(shaper.consumeDownload("flow", 4000))
        assertTrue(shaper.isDownloadThrottled())

        shaper.refundDownload(4000)
        assertFalse(shaper.isDownloadThrottled())
        assertTrue(shaper.consumeDownload("flow", 4000))
        assertTrue(shaper.consumeUpload("flow", 8000))
    }

    @Test
    fun remoteReceiveBufferFollowsTheDownloadLimitAndStaysDefaultWhenUnlimited() {
        val unlimited = shaper(downloadKbps = 0, uploadKbps = 0)
        assertEquals(0, unlimited.remoteReceiveBufferBytes())

        // 256 Kbps = 32,000 B/s; /4 = 8,000 -> clamped up to the 16 KB floor.
        val limited = shaper(downloadKbps = 256, uploadKbps = 256)
        assertEquals(16_384, limited.remoteReceiveBufferBytes())

        // 20 Mbps = 2,500,000 B/s; /4 = 625,000 -> clamped down to the 256 KB cap.
        val fast = shaper(downloadKbps = 20_000, uploadKbps = 20_000)
        assertEquals(262_144, fast.remoteReceiveBufferBytes())

        // Disabling shaping restores the platform default immediately.
        fast.setEnabled(false)
        assertEquals(0, fast.remoteReceiveBufferBytes())
    }

    @Test
    fun remoteReceiveBufferFollowsLiveRateUpdatesAndSkipsAMissingDownloadLimit() {
        // Only the upload direction is limited: nothing to cap on the download sockets.
        assertEquals(0, shaper(downloadKbps = 0, uploadKbps = 256).remoteReceiveBufferBytes())

        val limited = shaper(downloadKbps = 512, uploadKbps = 512)
        // 512 Kbps = 64,000 B/s; /4 = 16,000 -> clamped up to the 16 KB floor.
        assertEquals(16_384, limited.remoteReceiveBufferBytes())

        // 1 Mbps = 125,000 B/s; /4 = 31,250.
        limited.updateRates(downloadKbps = 1_000, uploadKbps = 512, nowNanos = nowNs)
        assertEquals(31_250, limited.remoteReceiveBufferBytes())

        // 10 Mbps = 1,250,000 B/s; /4 = 312,500 -> clamped down to the 256 KB cap.
        limited.updateRates(downloadKbps = 10_000, uploadKbps = 512, nowNanos = nowNs)
        assertEquals(262_144, limited.remoteReceiveBufferBytes())

        // Switching the download direction to unlimited removes the cap.
        limited.updateRates(downloadKbps = 0, uploadKbps = 512, nowNanos = nowNs)
        assertEquals(0, limited.remoteReceiveBufferBytes())
    }

    @Test
    fun ratesAreClampedToDocumentedRange() {
        val shaper = shaper(downloadKbps = 1, uploadKbps = 50_000)
        assertEquals(64, shaper.currentDownloadKbps())
        assertEquals(20_000, shaper.currentUploadKbps())
    }
}
