package com.netpilot.app.service.vpn

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ByteQueueTest {

    @Test
    fun fifoWrapAroundAndShrinkWorkWithoutDataLoss() {
        val queue = ByteQueue(initialCapacity = 32)
        val large = ByteArray(100_000) { (it % 251).toByte() }
        queue.append(large)
        assertEquals(100_000, queue.size)

        val head = queue.peek(40_000)
        assertArrayEquals(large.copyOfRange(0, 40_000), head)
        queue.discard(40_000)
        assertEquals(60_000, queue.size)

        val tail = queue.peek(60_000)
        assertArrayEquals(large.copyOfRange(40_000, 100_000), tail)
        queue.discard(60_000)
        assertTrue(queue.isEmpty)

        // Append again after shrinking to ensure circular buffer remains valid.
        val small = byteArrayOf(1, 2, 3, 4, 5)
        queue.append(small)
        assertArrayEquals(small, queue.peek(5))
    }
}
