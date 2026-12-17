package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.AppUsageSummary
import com.netpilot.app.domain.model.DataPackage
import com.netpilot.app.domain.model.DisplayUnit
import java.time.ZoneId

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

    /**
     * Today's device total for the widget, excluding the aggregate `uid:-1` row and saturating
     * instead of wrapping on overflow (same policy as the dashboard).
     */
    fun deviceTodayBytes(summaries: List<AppUsageSummary>): Long = ByteTotals.sumSaturated(
        summaries
            .filter { it.packageName != "uid:-1" }
            .map { ByteTotals.addSaturated(it.rxBytes, it.txBytes) },
    )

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
        val (primaryPkg, primaryForecast) = PackagePriority.mostCritical(forecasts)
            ?: return WidgetSummary( // unreachable: activeOnly is not empty
                vpnRunning = vpnRunning,
                todayUsageFormatted = todayUsageFormatted,
                packageSummaryText = NO_ACTIVE_PACKAGE_TEXT,
                hasActivePackage = false,
                primaryPackageRemainingPercent = null,
            )
        val displayPercent = PackagePriority.remainingPercent(
            limitBytes = primaryPkg.limitBytes,
            remainingBytes = primaryForecast.remainingBytes,
            usedPercent = primaryForecast.usedPercent,
        )
        val exhausted = displayPercent == 0

        val countSuffix = if (activeOnly.size > 1) " (+${activeOnly.size - 1})" else ""
        val packageSummaryText = if (exhausted) {
            "${primaryPkg.name}$countSuffix: انتهت (0%)"
        } else {
            "${primaryPkg.name}$countSuffix: متبقي $displayPercent%"
        }

        return WidgetSummary(
            vpnRunning = vpnRunning,
            todayUsageFormatted = todayUsageFormatted,
            packageSummaryText = packageSummaryText,
            hasActivePackage = true,
            primaryPackageRemainingPercent = displayPercent,
        )
    }
}
