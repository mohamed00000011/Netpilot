package com.netpilot.app.data.repository

import com.netpilot.app.data.local.db.dao.PackageAlertLogDao
import com.netpilot.app.data.local.db.entities.PackageAlertLogEntity
import com.netpilot.app.domain.engine.PackageCalculator
import com.netpilot.app.domain.model.DataPackage
import kotlin.math.roundToLong

/**
 * Evaluates package alert thresholds and records each triggered threshold once per
 * (packageId + cycleKey + thresholdPercent) in `package_alert_logs`
 * (docs/02-requirements.md PKG-05, docs/07-database-privacy.md §1).
 */
class PackageAlertEvaluator(
    private val alertLogDao: PackageAlertLogDao,
    private val nowProvider: () -> Long = System::currentTimeMillis,
) {

    data class Trigger(
        val packageId: Long,
        val packageName: String,
        val cycleKey: String,
        val thresholdPercent: Int,
        val usedPercent: Double,
        val usedBytes: Long,
        val limitBytes: Long,
    )

    /**
     * Returns only the newly triggered alerts. 100% is always evaluated even when the
     * package only lists a custom threshold (for example 80%).
     */
    suspend fun evaluate(
        pkg: DataPackage,
        alertsEnabled: Boolean,
        canNotify: Boolean = true,
        nowMs: Long = nowProvider(),
    ): List<Trigger> {
        if (!alertsEnabled || !canNotify || !pkg.isActive || pkg.limitBytes <= 0L) return emptyList()
        val forecast = PackageCalculator.calculate(pkg, nowMs)
        if (forecast.usedPercent <= 0.0) return emptyList()

        val thresholds = (pkg.alertThresholds.filter { it > 0 } + 100)
            .distinct()
            .sorted()
        val alerted = alertLogDao.getAlertedThresholds(pkg.id, forecast.cycleKey).toSet()
        // The packages screen shows the rounded percentage, so the alert must fire on the
        // same number the user sees (79.6% is displayed as 80%).
        val displayedPercent = forecast.usedPercent.roundToLong()
        val triggers = ArrayList<Trigger>()
        for (threshold in thresholds) {
            if (displayedPercent < threshold.toLong()) continue
            if (threshold in alerted) continue
            val rowId = try {
                alertLogDao.insert(
                    PackageAlertLogEntity(
                        packageId = pkg.id,
                        cycleKey = forecast.cycleKey,
                        thresholdPercent = threshold,
                        triggeredAt = nowMs,
                    ),
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: RuntimeException) {
                // The package may have been deleted while syncing; its FK insert fails.
                -1L
            }
            if (rowId > 0L) {
                triggers += Trigger(
                    packageId = pkg.id,
                    packageName = pkg.name,
                    cycleKey = forecast.cycleKey,
                    thresholdPercent = threshold,
                    usedPercent = forecast.usedPercent,
                    usedBytes = forecast.usedBytes,
                    limitBytes = pkg.limitBytes,
                )
            }
        }
        return triggers
    }
}
