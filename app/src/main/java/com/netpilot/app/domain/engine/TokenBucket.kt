package com.netpilot.app.domain.engine

/**
 * Pure Kotlin Token Bucket rate limiter (docs/05-vpn-engine.md §2).
 *
 * SI units: 1 Kbps = 1,000 bps = 125 B/s.
 * 64 Kbps = 8,000 B/s, 20 Mbps = 2,500,000 B/s.
 * Burst capacity = rateBytesPerSec, with a minimum of 4096 bytes.
 */
class TokenBucket(
    initialKbps: Int,
    nowNanos: Long,
) {
    init {
        require(initialKbps > 0) { "kbps must be positive" }
    }

    @Volatile
    var rateBytesPerSec: Long = bytesPerSecond(initialKbps)
        private set

    @Volatile
    var capacityBytes: Long = capacityFor(rateBytesPerSec)
        private set

    @get:Synchronized
    var availableTokens: Double = capacityBytes.toDouble()
        private set

    private var lastRefillNs: Long = nowNanos

    @Synchronized
    fun consume(bytes: Int, nowNanos: Long): ConsumeResult {
        if (bytes <= 0) return ConsumeResult.Allowed(0)
        refill(nowNanos)
        val allowed = minOf(bytes.toLong(), capacityBytes).toInt()
        if (availableTokens + EPSILON >= allowed) {
            availableTokens = (availableTokens - allowed).coerceAtLeast(0.0)
            return ConsumeResult.Allowed(allowed)
        }
        return ConsumeResult.Throttled(nanosUntilAvailable(bytes, nowNanos))
    }

    @Synchronized
    fun nanosUntilAvailable(bytes: Int, nowNanos: Long): Long {
        if (bytes <= 0) return 0L
        refill(nowNanos)
        val needed = minOf(bytes.toLong(), capacityBytes).toDouble()
        val deficit = needed - availableTokens
        if (deficit <= EPSILON) return 0L
        val waitNanos = (deficit / rateBytesPerSec.toDouble()) * NANOS_PER_SECOND
        return kotlin.math.ceil(waitNanos).toLong().coerceAtLeast(1L)
    }

    @Synchronized
    fun updateRate(kbps: Int, nowNanos: Long = lastRefillNs) {
        require(kbps > 0) { "kbps must be positive" }
        refill(nowNanos)
        val newRate = bytesPerSecond(kbps)
        val raised = newRate > rateBytesPerSec
        rateBytesPerSec = newRate
        capacityBytes = capacityFor(rateBytesPerSec)
        availableTokens = if (raised) {
            // Raising the limit must not keep the connection throttled by the old slow
            // bucket balance: refresh the bucket to the new capacity immediately (v1.0.10).
            capacityBytes.toDouble()
        } else {
            availableTokens.coerceAtMost(capacityBytes.toDouble())
        }
    }

    /** Refreshes the bucket to full capacity at [nowNanos] (e.g. when shaping is turned off). */
    @Synchronized
    fun refillToFull(nowNanos: Long = lastRefillNs) {
        refill(nowNanos)
        availableTokens = capacityBytes.toDouble()
    }

    /**
     * Returns tokens that were reserved but not actually sent (partial/zero socket write).
     * Tokens never exceed the bucket capacity.
     */
    @Synchronized
    fun refund(bytes: Int) {
        if (bytes <= 0) return
        availableTokens = minOf(capacityBytes.toDouble(), availableTokens + bytes)
    }

    private fun refill(nowNanos: Long) {
        val elapsedNs = nowNanos - lastRefillNs
        if (elapsedNs <= 0L) return
        val added = (elapsedNs.toDouble() / NANOS_PER_SECOND) * rateBytesPerSec.toDouble()
        availableTokens = minOf(capacityBytes.toDouble(), availableTokens + added)
        lastRefillNs = nowNanos
    }

    sealed interface ConsumeResult {
        data class Allowed(val bytes: Int) : ConsumeResult
        data class Throttled(val waitNanos: Long) : ConsumeResult
    }

    companion object {
        const val NANOS_PER_SECOND = 1_000_000_000.0
        const val BYTES_PER_KBPS = 125L
        const val MIN_CAPACITY_BYTES = 4096L
        private const val EPSILON = 1e-6

        fun bytesPerSecond(kbps: Int): Long = kbps.toLong() * BYTES_PER_KBPS

        fun capacityFor(rateBytesPerSec: Long): Long =
            maxOf(MIN_CAPACITY_BYTES, rateBytesPerSec)
    }
}
