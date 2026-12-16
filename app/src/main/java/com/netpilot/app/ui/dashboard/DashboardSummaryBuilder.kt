package com.netpilot.app.ui.dashboard

import com.netpilot.app.domain.engine.PackageCalculator
import com.netpilot.app.domain.model.DataPackage
import java.time.ZoneId

/**
 * Pure Kotlin aggregation for the Dashboard summary (docs/06-ui-screens.md §2).
 * Kept free of Android/Compose imports so it is unit tested on the JVM.
 */
data class DashboardAppEntry(
    val key: String,
    val label: String,
    val isSystemApp: Boolean,
    val isDeleted: Boolean,
    val rxBytes: Long,
    val txBytes: Long,
) {
    val totalBytes: Long
        get() = rxBytes + txBytes
}

data class DashboardTopApp(
    val entry: DashboardAppEntry,
    val progress: Float,
)

data class DashboardPackageCard(
    val id: Long,
    val name: String,
    val usedBytes: Long,
    val limitBytes: Long,
    val remainingBytes: Long,
    val usedPercent: Float,
    val estimatedDaysLeft: Int?,
    val willLastUntilRenewal: Boolean,
) {
    val exhausted: Boolean
        get() = remainingBytes <= 0L
}

data class DashboardSpeedSummary(
    val enabled: Boolean,
    val downloadKbps: Int,
    val uploadKbps: Int,
) {
    val hasLimit: Boolean
        get() = downloadKbps > 0 || uploadKbps > 0
}

object DashboardSummaryBuilder {

    const val TOP_APPS_LIMIT = 5
    private const val UID_ALL_KEY = "uid:-1"

    /** Highest-usage apps first (ties by label), capped at [limit]. */
    fun topApps(
        entries: List<DashboardAppEntry>,
        limit: Int = TOP_APPS_LIMIT,
    ): List<DashboardTopApp> {
        if (limit <= 0) return emptyList()
        val top = entries
            .filter { it.key != UID_ALL_KEY && it.totalBytes > 0L }
            .sortedWith(
                compareByDescending<DashboardAppEntry> { it.totalBytes }
                    .thenBy { it.label.lowercase() },
            )
            .take(limit)
        val maxTotal = top.maxOfOrNull { it.totalBytes } ?: 0L
        return top.map { entry ->
            DashboardTopApp(
                entry = entry,
                progress = if (maxTotal > 0L) {
                    entry.totalBytes.toFloat() / maxTotal.toFloat()
                } else {
                    0f
                },
            )
        }
    }

    /** Builds cards for active packages only. */
    fun activePackageCards(
        packages: List<DataPackage>,
        nowMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): List<DashboardPackageCard> =
        packages.filter { it.isActive }.map { pkg ->
            val forecast = PackageCalculator.calculate(pkg, nowMs, zoneId)
            DashboardPackageCard(
                id = pkg.id,
                name = pkg.name,
                usedBytes = forecast.usedBytes,
                limitBytes = pkg.limitBytes,
                remainingBytes = forecast.remainingBytes,
                usedPercent = (forecast.usedPercent / 100.0).coerceIn(0.0, 1.0).toFloat(),
                estimatedDaysLeft = forecast.estimatedDaysLeft,
                willLastUntilRenewal = forecast.willLastUntilRenewal,
            )
        }

    fun speedSummary(
        enabled: Boolean,
        downloadKbps: Int,
        uploadKbps: Int,
    ): DashboardSpeedSummary = DashboardSpeedSummary(
        enabled = enabled,
        downloadKbps = downloadKbps.coerceAtLeast(0),
        uploadKbps = uploadKbps.coerceAtLeast(0),
    )

    /** Total current-cycle usage for all active package cards (0 when none). */
    fun cycleUsageTotal(cards: List<DashboardPackageCard>): Long {
        var total = 0L
        for (card in cards) {
            val used = card.usedBytes.coerceAtLeast(0L)
            total = if (total > Long.MAX_VALUE - used) Long.MAX_VALUE else total + used
        }
        return total
    }
}
