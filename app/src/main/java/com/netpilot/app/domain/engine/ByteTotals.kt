package com.netpilot.app.domain.engine

/**
 * Overflow-safe additions for byte totals. Values never wrap around to a negative number:
 * they saturate at [Long.MAX_VALUE].
 */
object ByteTotals {

    fun sumSaturated(values: Iterable<Long>): Long {
        var total = 0L
        for (value in values) {
            total = addSaturated(total, value.coerceAtLeast(0L))
        }
        return total
    }

    fun addSaturated(a: Long, b: Long): Long {
        val left = a.coerceAtLeast(0L)
        val right = b.coerceAtLeast(0L)
        return if (left > Long.MAX_VALUE - right) Long.MAX_VALUE else left + right
    }
}
