package com.netpilot.app.service.vpn

import com.netpilot.app.domain.engine.TokenBucket

/**
 * Independent download/upload Token Bucket shaper (docs/05-vpn-engine.md §2).
 *
 * - Limits are in Kbps and clamped to 64..20000; 0 means unlimited for that direction.
 * - Rate updates are applied live without closing existing connections.
 * - Consumption never sleeps; callers retry when [nextWakeupDelayMs] elapses.
 */
class TokenBucketTrafficShaper(
    downloadKbps: Int,
    uploadKbps: Int,
    enabled: Boolean = true,
    private val timeProvider: () -> Long = System::nanoTime,
) : TrafficShaper {

    private val lock = Any()

    @Volatile
    override var enabled: Boolean = enabled
        private set

    private var downloadLimitKbps: Int = sanitizeRate(downloadKbps)
    private var uploadLimitKbps: Int = sanitizeRate(uploadKbps)
    private var downloadBucket: TokenBucket? = null
    private var uploadBucket: TokenBucket? = null
    private var downloadWakeAtNs: Long = 0L
    private var uploadWakeAtNs: Long = 0L

    init {
        val now = timeProvider()
        if (downloadLimitKbps > 0) downloadBucket = TokenBucket(downloadLimitKbps, now)
        if (uploadLimitKbps > 0) uploadBucket = TokenBucket(uploadLimitKbps, now)
    }

    fun setEnabled(enabled: Boolean) {
        this.enabled = enabled
        synchronized(lock) {
            if (!enabled) {
                // Stopping throttling must clear wake timers and refresh both buckets so a
                // later re-enable does not start from the old slow balance (v1.0.10).
                val now = timeProvider()
                downloadWakeAtNs = 0L
                uploadWakeAtNs = 0L
                downloadBucket?.refillToFull(now)
                uploadBucket?.refillToFull(now)
            }
        }
    }

    fun updateRates(
        downloadKbps: Int,
        uploadKbps: Int,
        nowNanos: Long = timeProvider(),
    ) {
        val safeDownload = sanitizeRate(downloadKbps)
        val safeUpload = sanitizeRate(uploadKbps)
        synchronized(lock) {
            if (safeDownload != downloadLimitKbps) {
                downloadLimitKbps = safeDownload
                downloadBucket = updateBucket(downloadBucket, safeDownload, nowNanos)
                downloadWakeAtNs = 0L
            }
            if (safeUpload != uploadLimitKbps) {
                uploadLimitKbps = safeUpload
                uploadBucket = updateBucket(uploadBucket, safeUpload, nowNanos)
                uploadWakeAtNs = 0L
            }
        }
    }

    override fun consumeUpload(flowKey: String, bytes: Int): Boolean =
        consume(bytes, upload = true)

    override fun consumeDownload(flowKey: String, bytes: Int): Boolean =
        consume(bytes, upload = false)

    override fun refundUpload(bytes: Int) = refund(bytes, upload = true)

    override fun refundDownload(bytes: Int) = refund(bytes, upload = false)

    private fun refund(bytes: Int, upload: Boolean) {
        if (bytes <= 0) return
        synchronized(lock) {
            val bucket = if (upload) uploadBucket else downloadBucket
            bucket?.refund(bytes)
            // Refunded tokens can be used right away, so any pending wake is no longer needed.
            if (upload) uploadWakeAtNs = 0L else downloadWakeAtNs = 0L
        }
    }

    override fun nextWakeupDelayMs(): Long {
        if (!enabled) return 0L
        val now = timeProvider()
        return synchronized(lock) {
            clearExpiredWakeupsLocked(now)
            var earliest = Long.MAX_VALUE
            for (wake in longArrayOf(downloadWakeAtNs, uploadWakeAtNs)) {
                if (wake <= 0L) continue
                val remainingNs = (wake - now).coerceAtLeast(0L)
                val ms = ((remainingNs + NANOS_PER_MS - 1L) / NANOS_PER_MS).coerceAtLeast(1L)
                if (ms < earliest) earliest = ms
            }
            if (earliest == Long.MAX_VALUE) 0L else earliest
        }
    }

    override fun isUploadThrottled(): Boolean {
        if (!enabled) return false
        val now = timeProvider()
        return synchronized(lock) {
            clearExpiredWakeupsLocked(now)
            uploadWakeAtNs > 0L
        }
    }

    override fun isDownloadThrottled(): Boolean {
        if (!enabled) return false
        val now = timeProvider()
        return synchronized(lock) {
            clearExpiredWakeupsLocked(now)
            downloadWakeAtNs > 0L
        }
    }

    private fun clearExpiredWakeupsLocked(now: Long) {
        if (downloadWakeAtNs > 0L && now >= downloadWakeAtNs) downloadWakeAtNs = 0L
        if (uploadWakeAtNs > 0L && now >= uploadWakeAtNs) uploadWakeAtNs = 0L
    }

    override fun maxTransferChunkBytes(defaultBytes: Int): Int {
        if (!enabled) return defaultBytes
        return synchronized(lock) {
            var limit = defaultBytes.toLong()
            val download = downloadBucket
            if (download != null) limit = minOf(limit, download.capacityBytes)
            val upload = uploadBucket
            if (upload != null) limit = minOf(limit, upload.capacityBytes)
            limit.coerceIn(1L, defaultBytes.toLong()).toInt()
        }
    }

    override fun maxUploadQueueBytes(defaultBytes: Int): Int =
        advertisedReceiveWindowBytes(defaultBytes)

    override fun downloadBufferBytes(defaultBytes: Int): Int {
        if (!enabled) return defaultBytes
        return synchronized(lock) {
            val bucket = downloadBucket ?: return defaultBytes
            minOf(defaultBytes.toLong(), bucket.capacityBytes)
                .coerceAtLeast(MIN_BUFFER_BYTES)
                .coerceAtMost(defaultBytes.toLong())
                .toInt()
        }
    }

    override fun advertisedReceiveWindowBytes(defaultBytes: Int): Int {
        if (!enabled) return defaultBytes
        return synchronized(lock) {
            val bucket = uploadBucket ?: return defaultBytes
            val proportional = bucket.rateBytesPerSec / 2L
            minOf(defaultBytes.toLong(), maxOf(MIN_RWND_BYTES, proportional))
                .coerceAtMost(defaultBytes.toLong())
                .toInt()
        }
    }

    override fun remoteReceiveBufferBytes(): Int {
        if (!enabled) return 0
        return synchronized(lock) {
            val bucket = downloadBucket ?: return 0
            (bucket.rateBytesPerSec / 4L)
                .coerceIn(MIN_REMOTE_RCVBUF_BYTES, MAX_REMOTE_RCVBUF_BYTES)
                .toInt()
        }
    }

    internal fun currentDownloadKbps(): Int = synchronized(lock) { downloadLimitKbps }

    internal fun currentUploadKbps(): Int = synchronized(lock) { uploadLimitKbps }

    private fun consume(bytes: Int, upload: Boolean): Boolean {
        if (!enabled || bytes <= 0) return true
        val now = timeProvider()
        synchronized(lock) {
            if (!enabled) return true
            val bucket = if (upload) uploadBucket else downloadBucket
            if (bucket == null) return true
            // A request larger than the whole bucket capacity would only be charged partially
            // (TokenBucket caps at capacity) while the full payload is sent. Reject it instead
            // so the configured rate can never be exceeded; callers bound chunks to capacity.
            if (bytes.toLong() > bucket.capacityBytes) {
                val wake = now + NANOS_PER_SECOND
                if (upload) uploadWakeAtNs = wake else downloadWakeAtNs = wake
                return false
            }
            return when (val result = bucket.consume(bytes, now)) {
                is TokenBucket.ConsumeResult.Allowed -> {
                    if (upload) uploadWakeAtNs = 0L else downloadWakeAtNs = 0L
                    true
                }
                is TokenBucket.ConsumeResult.Throttled -> {
                    val wake = now + result.waitNanos
                    if (upload) uploadWakeAtNs = wake else downloadWakeAtNs = wake
                    false
                }
            }
        }
    }

    private fun updateBucket(existing: TokenBucket?, kbps: Int, nowNanos: Long): TokenBucket? {
        if (kbps <= 0) return null
        if (existing == null) return TokenBucket(kbps, nowNanos)
        existing.updateRate(kbps, nowNanos)
        return existing
    }

    companion object {
        const val MIN_KBPS = 64
        const val MAX_KBPS = 20_000
        private const val MIN_RWND_BYTES = 16_384L
        private const val MIN_BUFFER_BYTES = 4_096L
        private const val MIN_REMOTE_RCVBUF_BYTES = 16_384L
        private const val MAX_REMOTE_RCVBUF_BYTES = 262_144L
        private const val NANOS_PER_MS = 1_000_000L
        private const val NANOS_PER_SECOND = 1_000_000_000L

        fun sanitizeRate(kbps: Int): Int = if (kbps <= 0) 0 else kbps.coerceIn(MIN_KBPS, MAX_KBPS)
    }
}
