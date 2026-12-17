package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.DataPackage

/**
 * Resolves the shared "current cycle" start timestamp used identically by both the Dashboard
 * cycle summary and the Monitor `CURRENT_CYCLE` filter.
 */
object CycleRangeResolver {

    const val FALLBACK_WINDOW_MS = 30L * 24L * 60L * 60L * 1000L

    fun currentCycleStartMs(
        activePackages: List<DataPackage>,
        nowMs: Long,
    ): Long {
        val active = activePackages.filter { it.isActive }
        if (active.isEmpty()) {
            return (nowMs - FALLBACK_WINDOW_MS).coerceAtLeast(0L)
        }
        return active.minOf { pkg ->
            PackageAttribution.cycleStartMs(pkg, nowMs)
        }
    }
}
