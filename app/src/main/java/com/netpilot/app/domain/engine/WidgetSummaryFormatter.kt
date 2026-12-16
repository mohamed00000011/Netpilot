package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.DataPackage
import com.netpilot.app.domain.model.DisplayUnit
import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * Pure Kotlin formatter for the Home Screen Widget (docs/02-requirements.md WID-01).
 * Kept free of Android/Compose imports so it is unit tested on the JVM.
 */
data class WidgetSummary(
    val vpnRunning: Boolean,
    val todayUsageFormatted: String,
    val packageSummaryText: String,
    val hasActivePackage: Boolean,
    val primaryPackageRemainingPercent: Int?,
)

object WidgetSummaryFormatter {

    const val NO_ACTIVE_PACKAGE_TEXT = "لا توجد باقة نشطة"

    fun format(
        vpnRunning: Boolean,
        todayTotalBytes: Long,
        displayUnit: DisplayUnit,
        activePackages: List<DataPackage>,
        nowMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): WidgetSummary {
        val safeTodayBytes = todayTotalBytes.coerceAtLeast(0L)
        val todayUsageFormatted = ByteFormatters.formatBytes(safeTodayBytes, displayUnit)

        val activeOnly = activePackages.filter { it.isActive }
        if (activeOnly.isEmpty()) {
            return WidgetSummary(
                vpnRunning = vpnRunning,
                todayUsageFormatted = todayUsageFormatted,
                packageSummaryText = NO_ACTIVE_PACKAGE_TEXT,
                hasActivePackage = false,
                primaryPackageRemainingPercent = null,
            )
        }

        val forecasts = activeOnly.map { pkg ->
            pkg to PackageCalculator.calculate(pkg, nowMs, zoneId)
        }
        val (primaryPkg, primaryForecast) = forecasts.minBy { (pkg, forecast) ->
            remainingPercentFor(pkg, forecast)
        }
        val remainingPercent = remainingPercentFor(primaryPkg, primaryForecast)

        val countSuffix = if (activeOnly.size > 1) " (+${activeOnly.size - 1})" else ""
        val packageSummaryText = if (remainingPercent <= 0) {
            "${primaryPkg.name}$countSuffix: انتهت (0%)"
        } else {
            "${primaryPkg.name}$countSuffix: متبقي $remainingPercent%"
        }

        return WidgetSummary(
            vpnRunning = vpnRunning,
            todayUsageFormatted = todayUsageFormatted,
            packageSummaryText = packageSummaryText,
            hasActivePackage = true,
            primaryPackageRemainingPercent = remainingPercent,
        )
    }

    private fun remainingPercentFor(pkg: DataPackage, forecast: com.netpilot.app.domain.model.PackageForecast): Int =
        if (pkg.limitBytes <= 0L || forecast.remainingBytes == 0L) {
            0
        } else {
            (100.0 - forecast.usedPercent).coerceIn(0.0, 100.0).roundToInt()
        }
}
