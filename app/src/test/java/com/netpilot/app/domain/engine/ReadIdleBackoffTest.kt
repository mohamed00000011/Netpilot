package com.netpilot.app.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class ReadIdleBackoffTest {

    @Test
    fun sleepDoublesFromTheMinimumUntilTheCap() {
        var current = ReadIdleBackoff.afterData()
        assertEquals(ReadIdleBackoff.MIN_SLEEP_MS, current)

        val seen = mutableListOf(current)
        repeat(6) {
            current = ReadIdleBackoff.afterIdle(current)
            seen.add(current)
        }

        assertEquals(listOf(2L, 4L, 8L, 16L, 20L, 20L, 20L), seen)
    }

    @Test
    fun invalidInputsNeverFallBelowTheMinimum() {
        assertEquals(4L, ReadIdleBackoff.afterIdle(0L))
        assertEquals(4L, ReadIdleBackoff.afterIdle(-10L))
        assertEquals(ReadIdleBackoff.MAX_SLEEP_MS, ReadIdleBackoff.afterIdle(Long.MAX_VALUE / 2))
    }
}
