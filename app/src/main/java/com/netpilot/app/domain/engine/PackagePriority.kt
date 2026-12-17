package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.DataPackage
import com.netpilot.app.domain.model.PackageForecast
import kotlin.math.roundToInt

/**
 * Shared "which package needs attention" logic used by the widget and the Dashboard so
 * both screens always show the same package for the same data.
 */
object PackagePriority {

    /**
     * Remaining percent as shown to the user: rounded, clamped to 0..100, and never 0
     * while bytes remain (a 99.96% full package shows 1%, not "exhausted").
     */
    fun remainingPercent(limitBytes: Long, remainingBytes: Long, usedPercent: Double): Int {
        if (limitBytes <= 0L || remainingBytes == 0L) return 0
        if (!usedPercent.isFinite()) return 100
        return (100.0 - usedPercent).coerceIn(0.0, 100.0).roundToInt().coerceAtLeast(1)
    }

    /**
     * The package that needs attention first: the lowest remaining percent. Ties keep
     * the first entry so the result is stable.
     */
    fun mostCritical(
        entries: List<Pair<DataPackage, PackageForecast>>,
    ): Pair<DataPackage, PackageForecast>? =
        entries.minByOrNull { (pkg, forecast) ->
            remainingPercent(pkg.limitBytes, forecast.remainingBytes, forecast.usedPercent)
        }
}
