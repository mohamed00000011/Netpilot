package com.netpilot.app.domain.engine

import com.netpilot.app.domain.engine.TokenBucket.ConsumeResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TokenBucketTest {

    @Test
    fun siUnitsMatchDocumentedValues() {
        assertEquals(8000L, TokenBucket.bytesPerSecond(64))
        assertEquals(2_500_000L, TokenBucket.bytesPerSecond(20_000))
        assertEquals(8000L, TokenBucket(64, 0L).capacityBytes)
        assertEquals(2_500_000L, TokenBucket(20_000, 0L).capacityBytes)
    }

    @Test
    fun smallRateUsesMinimumBurstCapacity() {
        // 1 Kbps = 125 B/s, so burst capacity is clamped to 4096 bytes.
        val bucket = TokenBucket(1, 0L)
        assertEquals(4096L, bucket.capacityBytes)
    }

    @Test
    fun consumeStartsWithFullBucketAndThrottlesAfterwards() {
        val bucket = TokenBucket(64, 0L)
        val first = bucket.consume(8000, 0L)
        assertEquals(ConsumeResult.Allowed(8000), first)

        val second = bucket.consume(1000, 0L)
        assertTrue(second is ConsumeResult.Throttled)
        assertEquals(125_000_000L, (second as ConsumeResult.Throttled).waitNanos)
    }

    @Test
    fun refillAddsTokensOverTime() {
        val bucket = TokenBucket(64, 0L)
        bucket.consume(8000, 0L)
        assertEquals(ConsumeResult.Throttled(125_000_000L), bucket.consume(1000, 0L))
        assertEquals(ConsumeResult.Allowed(1000), bucket.consume(1000, 125_000_000L))
        // From 125 ms to 1 s: 0.875 s * 8000 B/s = 7000 B available.
        assertEquals(ConsumeResult.Allowed(7000), bucket.consume(7000, 1_000_000_000L))
    }

    @Test
    fun tokensNeverExceedCapacity() {
        val bucket = TokenBucket(64, 0L)
        bucket.consume(8000, 0L)
        // After a long idle time, only one full bucket is available.
        val result = bucket.consume(7500, 100_000_000_000L)
        assertEquals(ConsumeResult.Allowed(7500), result)
        assertTrue(bucket.consume(1000, 100_000_000_000L) is ConsumeResult.Throttled)
    }

    @Test
    fun consumptionStaysWithinRateOverTime() {
        val bucket = TokenBucket(64, 0L) // 8000 B/s, capacity 8000
        val capacity = bucket.capacityBytes
        var totalConsumed = 0L
        var nowNs = 0L
        val stepNs = 10_000_000L // 10 ms
        repeat(1000) { // 10 seconds
            when (val result = bucket.consume(1000, nowNs)) {
                is ConsumeResult.Allowed -> totalConsumed += result.bytes
                is ConsumeResult.Throttled -> Unit
            }
            nowNs += stepNs
        }
        val maxAllowed = 8000L * 10 + capacity
        assertTrue("consumed=$totalConsumed must be <= $maxAllowed", totalConsumed <= maxAllowed)
        assertTrue("consumed=$totalConsumed must be close to the rate", totalConsumed >= 8000L * 9)
    }

    @Test
    fun requestLargerThanCapacityIsCappedToCapacity() {
        val bucket = TokenBucket(64, 0L)
        assertEquals(ConsumeResult.Allowed(8000), bucket.consume(50_000, 0L))
    }

    @Test
    fun updateRateChangesLimitImmediately() {
        val bucket = TokenBucket(64, 0L)
        bucket.consume(8000, 0L)

        bucket.updateRate(1000, 0L) // 125,000 B/s
        assertEquals(125_000L, bucket.rateBytesPerSec)
        assertEquals(125_000L, bucket.capacityBytes)
        assertEquals(ConsumeResult.Allowed(125_000), bucket.consume(125_000, 1_000_000_000L))

        bucket.updateRate(64, 1_000_000_000L)
        assertEquals(8000L, bucket.rateBytesPerSec)
        // Capacity shrank, so available tokens are clamped to 8000 at most.
        assertEquals(ConsumeResult.Allowed(8000), bucket.consume(8000, 2_000_000_000L))
    }

    @Test
    fun nanosUntilAvailableReportsExactWait() {
        val bucket = TokenBucket(64, 0L)
        bucket.consume(8000, 0L)
        assertEquals(0L, bucket.nanosUntilAvailable(0, 0L))
        assertEquals(500_000_000L, bucket.nanosUntilAvailable(4000, 0L))
        assertEquals(0L, bucket.nanosUntilAvailable(4000, 500_000_000L))
    }
}
