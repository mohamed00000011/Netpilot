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
    fun raisingRateRefreshesAvailableTokensImmediately() {
        val bucket = TokenBucket(64, 0L) // 8000 B/s
        assertEquals(ConsumeResult.Allowed(8000), bucket.consume(8000, 0L))
        assertEquals(0.0, bucket.availableTokens, 0.01)

        // Raising the rate must refill the bucket to the new capacity at once.
        bucket.updateRate(1000, 0L) // 125,000 B/s
        assertEquals(125_000L, bucket.capacityBytes)
        assertEquals(125_000.0, bucket.availableTokens, 0.01)
        assertEquals(ConsumeResult.Allowed(125_000), bucket.consume(125_000, 0L))
        assertTrue(bucket.consume(1, 0L) is ConsumeResult.Throttled)
    }

    @Test
    fun refillToFullRestoresCapacityWithoutWaiting() {
        val bucket = TokenBucket(64, 0L)
        assertEquals(ConsumeResult.Allowed(8000), bucket.consume(8000, 0L))
        assertTrue(bucket.consume(1000, 0L) is ConsumeResult.Throttled)

        bucket.refillToFull(0L)
        assertEquals(8000.0, bucket.availableTokens, 0.01)
        assertEquals(ConsumeResult.Allowed(8000), bucket.consume(8000, 0L))
    }

    @Test
    fun refundRestoresReservedTokensAfterPartialSend() {
        val bucket = TokenBucket(64, 0L) // 8000 B/s, capacity 8000
        assertEquals(ConsumeResult.Allowed(8000), bucket.consume(8000, 0L))
        assertTrue(bucket.consume(1000, 0L) is ConsumeResult.Throttled)

        // Only 3000 of the 8000 reserved bytes were written: give 5000 back.
        bucket.refund(5000)
        assertEquals(ConsumeResult.Allowed(5000), bucket.consume(5000, 0L))
        assertTrue(bucket.consume(1, 0L) is ConsumeResult.Throttled)
    }

    @Test
    fun refundNeverExceedsCapacityAndIgnoresNonPositiveValues() {
        val bucket = TokenBucket(64, 0L)
        bucket.consume(4000, 0L)
        bucket.refund(0)
        bucket.refund(-100)
        bucket.refund(1_000_000)
        assertEquals(ConsumeResult.Allowed(8000), bucket.consume(8000, 0L))
        assertTrue(bucket.consume(1, 0L) is ConsumeResult.Throttled)
    }

    @Test
    fun nanosUntilAvailableReportsExactWait() {
        val bucket = TokenBucket(64, 0L)
        bucket.consume(8000, 0L)
        assertEquals(0L, bucket.nanosUntilAvailable(0, 0L))
        assertEquals(500_000_000L, bucket.nanosUntilAvailable(4000, 0L))
        assertEquals(0L, bucket.nanosUntilAvailable(4000, 500_000_000L))
    }

    @Test(expected = IllegalArgumentException::class)
    fun nonPositiveInitialRateThrows() {
        TokenBucket(0, 0L)
    }

    @Test(expected = IllegalArgumentException::class)
    fun nonPositiveUpdateRateThrows() {
        TokenBucket(64, 0L).updateRate(0, 0L)
    }

    @Test
    fun handlesClockRollbackAndNonPositiveConsumeSafely() {
        val bucket = TokenBucket(64, 1_000_000_000L)
        assertEquals(ConsumeResult.Allowed(0), bucket.consume(0, 1_000_000_000L))
        assertEquals(ConsumeResult.Allowed(0), bucket.consume(-5, 1_000_000_000L))
        assertEquals(ConsumeResult.Allowed(8000), bucket.consume(8000, 500_000_000L))
        // Still throttled when clock moved backwards.
        assertTrue(bucket.consume(1, 500_000_000L) is ConsumeResult.Throttled)
    }

    @Test
    fun concurrentConsumeRefundAndUpdateRateNeverCorruptsTokens() {
        val bucket = TokenBucket(1000, 0L)
        val threads = (0 until 4).map { idx ->
            Thread {
                var ns = 0L
                repeat(500) { iter ->
                    ns += 1_000_000L
                    when {
                        idx == 0 && iter % 20 == 0 -> bucket.updateRate(if (iter % 40 == 0) 2000 else 500, ns)
                        iter % 5 == 0 -> {
                            if (bucket.consume(1000, ns) is ConsumeResult.Allowed) {
                                bucket.refund(250)
                            }
                        }
                        else -> bucket.consume(500, ns)
                    }
                    assertTrue(bucket.availableTokens >= 0.0)
                    assertTrue(bucket.availableTokens <= bucket.capacityBytes.toDouble() + 1e-6)
                }
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
    }
}
