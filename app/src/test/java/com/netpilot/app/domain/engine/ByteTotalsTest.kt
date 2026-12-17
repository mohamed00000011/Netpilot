package com.netpilot.app.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class ByteTotalsTest {

    @Test
    fun sumsNormalAndNegativeValues() {
        assertEquals(0L, ByteTotals.sumSaturated(emptyList()))
        assertEquals(30L, ByteTotals.sumSaturated(listOf(10L, -5L, 20L)))
    }

    @Test
    fun saturatesInsteadOfWrappingToNegative() {
        assertEquals(Long.MAX_VALUE, ByteTotals.addSaturated(Long.MAX_VALUE - 5L, 10L))
        assertEquals(
            Long.MAX_VALUE,
            ByteTotals.sumSaturated(listOf(Long.MAX_VALUE - 1L, 5L, 5L)),
        )
        assertEquals(Long.MAX_VALUE, ByteTotals.addSaturated(Long.MAX_VALUE, Long.MAX_VALUE))
    }
}
